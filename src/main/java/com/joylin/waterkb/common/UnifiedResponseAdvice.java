package com.joylin.waterkb.common;

import com.joylin.waterkb.vo.Response;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import reactor.core.publisher.Flux;

/**
 * 统一响应体包装：业务方法返回原始对象即可，此处包成 Response。
 */
@RestControllerAdvice
public class UnifiedResponseAdvice implements ResponseBodyAdvice<Object> {

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        Class<?> type = returnType.getParameterType();
        if (Flux.class.isAssignableFrom(type)) {
            return false;
        }
        if (byte[].class.equals(type)) {
            return false;
        }
        if (StringHttpMessageConverter.class.isAssignableFrom(converterType)) {
            return false;
        }
        if (Response.class.isAssignableFrom(type)) {
            return false;
        }
        // 文件下载与页面回退用 ResponseEntity 自带状态码和响应头，不再包装
        if (ResponseEntity.class.isAssignableFrom(type)) {
            return false;
        }
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (body instanceof Response<?>) {
            return body;
        }
        return Response.success(body);
    }
}
