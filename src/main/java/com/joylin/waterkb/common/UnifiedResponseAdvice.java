package com.joylin.waterkb.common;

import com.joylin.waterkb.vo.ApiResponse;
import com.joylin.waterkb.vo.ErrorResponseVO;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import reactor.core.publisher.Flux;

/**
 * 统一响应体包装：所有 HTTP 接口自动包成 ApiResponse{status,message,data}。
 * 业务代码只需返回原始对象，不用手动 new 响应对象（规范 3.5）。
 *
 * 排除：SSE 流式接口（Flux）、二进制下载（byte[]）、String 直出（走 StringHttpMessageConverter，
 * 包了会被 toString 破坏）、已经是 ApiResponse 的响应。
 */
@RestControllerAdvice
public class UnifiedResponseAdvice implements ResponseBodyAdvice<Object> {

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        Class<?> type = returnType.getParameterType();
        if (Flux.class.isAssignableFrom(type)) return false;       // SSE 流式
        if (byte[].class.equals(type)) return false;               // 二进制下载
        if (StringHttpMessageConverter.class.isAssignableFrom(converterType)) return false; // String 直出
        if (ApiResponse.class.isAssignableFrom(type)) return false; // 已包装
        // 二进制接口：spaFallback 返回 index.html、export 导出 CSV，
        // 返回类型是 ResponseEntity&lt;byte[]&gt;，MethodParameter 看不到泛型，按方法名排除
        String method = returnType.getMethod() == null ? "" : returnType.getMethod().getName();
        if ("spaFallback".equals(method) || "export".equals(method)) return false;
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (body instanceof ApiResponse<?>) return body;
        // 错误响应：ErrorResponseVO 的 code/message 转成 ApiResponse.error
        if (body instanceof ErrorResponseVO err) {
            return ApiResponse.error(err.code(), err.message());
        }
        // 其余响应统一包成功（错误响应都由 GlobalExceptionHandler 返回 ErrorResponseVO，上面已处理）
        return ApiResponse.success(body);
    }
}
