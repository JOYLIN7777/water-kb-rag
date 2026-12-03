package com.joylin.waterkb.common;

import static com.joylin.waterkb.common.ErrorCode.*;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.vo.Response;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.validation.BindException;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常处理：统一返回 Response 结构，并按业务码设置 HTTP 状态。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * multipart 配置，用于超限提示显示真实上限。
     */
    private final MultipartProperties multipartProperties;

    public GlobalExceptionHandler(MultipartProperties multipartProperties) {
        this.multipartProperties = multipartProperties;
    }

    /**
     * 业务异常。
     */
    @ExceptionHandler(BizException.class)
    public Response<Void> handleBiz(BizException e, HttpServletResponse response) {
        response.setStatus(httpStatusOf(e.code()));
        return Response.error(e.code(), e.getMessage());
    }

    /**
     * 业务校验类参数错误。
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public Response<Void> handleBadRequest(IllegalArgumentException e, HttpServletResponse response) {
        response.setStatus(HttpStatus.BAD_REQUEST.value());
        return Response.error(INVALID_ARGUMENT, e.getMessage());
    }

    /**
     * 参数校验失败。
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public Response<Void> handleValid(MethodArgumentNotValidException e, HttpServletResponse response) {
        response.setStatus(HttpStatus.BAD_REQUEST.value());
        return Response.error(INVALID_ARGUMENT, firstError(e.getBindingResult(), "参数校验失败"));
    }

    /**
     * 参数绑定失败。
     */
    @ExceptionHandler(BindException.class)
    public Response<Void> handleBind(BindException e, HttpServletResponse response) {
        response.setStatus(HttpStatus.BAD_REQUEST.value());
        return Response.error(INVALID_ARGUMENT, firstError(e.getBindingResult(), "参数绑定失败"));
    }

    /**
     * 业务状态冲突。
     */
    @ExceptionHandler(IllegalStateException.class)
    public Response<Void> handleState(IllegalStateException e, HttpServletResponse response) {
        response.setStatus(HttpStatus.CONFLICT.value());
        return Response.error(HttpStatus.CONFLICT.value(),
                e.getMessage() == null ? "状态冲突" : e.getMessage());
    }

    /**
     * 数据完整性冲突。
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public Response<Void> handleIntegrity(DataIntegrityViolationException e, HttpServletResponse response) {
        log.warn("数据完整性冲突：{}", e.getMessage());
        response.setStatus(HttpStatus.CONFLICT.value());
        return Response.error(HttpStatus.CONFLICT.value(), "数据已存在或关联冲突");
    }

    /**
     * 上传文件超限。
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public Response<Void> handleMaxUpload(MaxUploadSizeExceededException e, HttpServletResponse response) {
        var max = multipartProperties.getMaxFileSize();
        String readable = max.toGigabytes() >= 1 ? max.toGigabytes() + "GB" : max.toMegabytes() + "MB";
        response.setStatus(UPLOAD_TOO_LARGE);
        return Response.error(UPLOAD_TOO_LARGE, "文件超过大小限制（上限 " + readable + "）");
    }

    /**
     * 大模型接口调用失败，原始信息只写日志。
     */
    @ExceptionHandler(NonTransientAiException.class)
    public Response<Void> handleAiError(NonTransientAiException e, HttpServletResponse response) {
        log.error("大模型接口调用失败（requestId={}）：{}", MDC.get("requestId"), e.getMessage(), e);
        response.setStatus(HttpStatus.BAD_GATEWAY.value());
        return Response.error(AI_UPSTREAM, "大模型服务暂时不可用，请稍后重试");
    }

    /**
     * 静态资源不存在。
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public Response<Void> handleNoResource(NoResourceFoundException e, HttpServletResponse response) {
        response.setStatus(HttpStatus.NOT_FOUND.value());
        return Response.error(NOT_FOUND, "页面不存在或已下线");
    }

    /**
     * 兜底异常。
     */
    @ExceptionHandler(Exception.class)
    public Response<Void> handleOther(Exception e, HttpServletResponse response) {
        log.error("未处理异常：{}", e.getMessage(), e);
        response.setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
        String requestId = MDC.get("requestId");
        if (requestId != null) {
            response.setHeader("X-Request-Id", requestId);
        }
        return Response.error(INTERNAL, "服务内部异常，请稍后重试");
    }

    private static String firstError(BindingResult result, String fallback) {
        String msg = result.getAllErrors().isEmpty() ? fallback : result.getAllErrors().get(0).getDefaultMessage();
        return msg == null ? fallback : msg;
    }

    private static int httpStatusOf(int code) {
        return HttpStatus.resolve(code) == null ? HttpStatus.BAD_REQUEST.value() : code;
    }
}
