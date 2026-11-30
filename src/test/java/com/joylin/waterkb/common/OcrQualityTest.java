package com.joylin.waterkb.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** OCR 噪声过滤：工程示意图识别出 "=" "ee" 这类垃圾不能入库污染检索 */
class OcrQualityTest {

    @Test
    void detectsGarbageFromEngineeringDiagram() {
        assertTrue(OcrQuality.isGarbage("= ES ee nage ee s i Su\n\nnage ee s i Su"));
        assertTrue(OcrQuality.isGarbage("= = = = ="));
        assertTrue(OcrQuality.isGarbage(""));
        assertTrue(OcrQuality.isGarbage(null));
    }

    @Test
    void keepsRealChineseOcr() {
        assertFalse(OcrQuality.isGarbage("东江流域调研 木京水利枢纽 防洪调度方案"));
        assertFalse(OcrQuality.isGarbage("汛限水位 123.5 米"));
    }

    @Test
    void keepsLegibleEnglishText() {
        // 纯英文但字母占比高，不能误杀
        assertFalse(OcrQuality.isGarbage("Water resources management and flood control system"));
    }
}
