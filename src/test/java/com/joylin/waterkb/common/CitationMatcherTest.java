package com.joylin.waterkb.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 引用归因：只保留回答真正用到的片段。
 */
class CitationMatcherTest {

    private static Document doc(String text) {
        return new Document(text, Map.of("fileName", "t.docx"));
    }

    @DisplayName("片段内容出现在回答里时判为已引用")
    @Test
    void keepsChunkUsedByAnswer() {
        String chunk = "语音算法服务调用接口文档，内网地址10.78.71.129，政务外网地址10.78.134.129";
        String answer = "语音服务文档里写了两个地址：内网地址10.78.71.129，政务外网地址10.78.134.129。";
        List<Document> out = CitationMatcher.cited(List.of(doc(chunk), doc(chunk)), answer);
        assertEquals(2, out.size());
    }

    @DisplayName("与回答毫无公共内容的片段被剔除")
    @Test
    void dropsUnrelatedChunk() {
        Document used = doc("语音算法服务调用接口文档，内网地址10.78.71.129，政务外网地址10.78.134.129");
        Document noise = doc("统一认证与权限对接协议，登录密码必须用3加密，token放在请求头里");
        String answer = "语音服务文档里写了两个地址：内网地址10.78.71.129，政务外网地址10.78.134.129。";
        List<Document> out = CitationMatcher.cited(List.of(used, noise), answer);
        assertEquals(1, out.size());
        assertTrue(out.get(0).getText().contains("语音算法"));
    }

    @DisplayName("全部未命中时退回全部，避免误删")
    @Test
    void fallsBackWhenNothingMatches() {
        Document a = doc("完全无关的一段内容甲乙丙丁");
        Document b = doc("另一段毫不相干的内容戊己庚辛");
        List<Document> out = CitationMatcher.cited(List.of(a, b), "模型给出了一段没有引用原文的回答");
        assertEquals(2, out.size());
    }

    @DisplayName("单片段或空回答不做裁剪")
    @Test
    void skipsTrimmingForSingleHitOrEmptyAnswer() {
        Document only = doc("唯一片段");
        assertEquals(1, CitationMatcher.cited(List.of(only), "任意回答").size());
        assertEquals(2, CitationMatcher.cited(List.of(only, doc("x")), "").size());
    }

    @DisplayName("解析正文中的片段序号，兼容全角与连续标注")
    @Test
    void parsesMarkerIndexes() {
        assertEquals(List.of(1, 3), CitationMatcher.markerIndexes("第一句[1]，第三句[3]。"));
        assertEquals(List.of(2), CitationMatcher.markerIndexes("结论见【2】。"));
        assertEquals(List.of(1, 2, 4), CitationMatcher.markerIndexes("综合[1][2]与[4]"));
        assertEquals(List.of(), CitationMatcher.markerIndexes("没有任何标注"));
        assertEquals(List.of(), CitationMatcher.markerIndexes(null));
    }

    @DisplayName("有标注时按序号取片段，忽略未标注的")
    @Test
    void resolveByMarkers() {
        Document a = doc("片段一的内容");
        Document b = doc("片段二的内容");
        Document c = doc("片段三的内容");
        List<Document> out = CitationMatcher.resolve(List.of(a, b, c), "根据资料[2]可得结论。");
        assertEquals(1, out.size());
        assertEquals(b, out.get(0));
    }

    @DisplayName("序号越界时忽略该标注")
    @Test
    void ignoresOutOfRangeMarkers() {
        Document a = doc("片段一的内容甲乙丙丁");
        List<Document> out = CitationMatcher.resolve(List.of(a), "依据[5]的说法，片段一的内容甲乙丙丁如此。");
        assertEquals(1, out.size());
    }

    @DisplayName("没有标注时退回内容重合度判断")
    @Test
    void resolveFallsBackToCoverage() {
        Document used = doc("语音算法服务调用接口文档，内网地址10.78.71.129");
        Document noise = doc("统一认证与权限对接协议，登录密码必须加密传输");
        List<Document> out = CitationMatcher.resolve(List.of(used, noise),
                "语音算法服务调用接口文档的内网地址是10.78.71.129。");
        assertEquals(1, out.size());
        assertTrue(out.get(0).getText().contains("语音算法"));
    }
}
