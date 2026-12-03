package com.joylin.waterkb.common;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * 业务指标埋点。
 */
@Component
public class MetricsRecorder {

    private final Counter chatRequests;
    private final Counter chatDegraded;
    private final Counter loginFailures;
    private final Counter docIngest;

    public MetricsRecorder(MeterRegistry registry) {
        this.chatRequests = Counter.builder("waterkb.chat.requests")
                .description("问答请求次数").register(registry);
        this.chatDegraded = Counter.builder("waterkb.chat.degraded")
                .description("问答降级次数").register(registry);
        this.loginFailures = Counter.builder("waterkb.login.failures")
                .description("登录失败次数").register(registry);
        this.docIngest = Counter.builder("waterkb.doc.ingest")
                .description("文档入库次数").register(registry);
    }

    /**
     * 记录一次问答请求。
     */
    public void chatRequest() {
        chatRequests.increment();
    }

    /**
     * 记录一次问答降级。
     */
    public void chatDegraded() {
        chatDegraded.increment();
    }

    /**
     * 记录一次登录失败。
     */
    public void loginFailure() {
        loginFailures.increment();
    }

    /**
     * 记录一次文档入库。
     */
    public void docIngest() {
        docIngest.increment();
    }
}
