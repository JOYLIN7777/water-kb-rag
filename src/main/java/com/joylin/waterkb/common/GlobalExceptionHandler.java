package com.joylin.waterkb.common;

import static com.joylin.waterkb.common.ErrorCode.*;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.validation.BindException;

import com.joylin.waterkb.vo.ErrorResponseVO;

/**
 * 全局异常处理：统一返回 {code, message} 结构与真实 HTTP 状态码。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * multipart 配置（用于超限提示动态显示真实上限，避免提示文案与配置脱节）
     */
    private final MultipartProperties multipartProperties;

    public GlobalExceptionHandler(MultipartProperties multipartProperties) {
        this.multipartProperties = multipartProperties;
    }

    /**
     * 业务校验类错误：400
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponseVO> handleBadRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(new ErrorResponseVO(INVALID_ARGUMENT, e.getMessage()));
    }

    /**
     * 参数校验失败：400（取首条校验消息，避免前端拿到一堆字段错误）
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponseVO> handleValid(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getAllErrors().isEmpty() ? "参数校验失败"
                : e.getBindingResult().getAllErrors().get(0).getDefaultMessage();
        return ResponseEntity.badRequest().body(new ErrorResponseVO(INVALID_ARGUMENT, msg == null ? "参数校验失败" : msg));
    }

    /**
     * 参数绑定失败：400
     */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<ErrorResponseVO> handleBind(BindException e) {
        String msg = e.getBindingResult().getAllErrors().isEmpty() ? "参数绑定失败"
                : e.getBindingResult().getAllErrors().get(0).getDefaultMessage();
        return ResponseEntity.badRequest().body(new ErrorResponseVO(INVALID_ARGUMENT, msg == null ? "参数绑定失败" : msg));
    }

    /**
     * 状态冲突：409（Service 层 IllegalStateException 明确表达业务状态不对）
     */
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ErrorResponseVO> handleState(IllegalStateException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ErrorResponseVO(HttpStatus.CONFLICT.value(), e.getMessage() == null ? "状态冲突" : e.getMessage()));
    }

    /**
     * 数据完整性冲突：409（唯一约束、外键约束等）
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponseVO> handleIntegrity(DataIntegrityViolationException e) {
        log.warn("数据完整性冲突：{}", e.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ErrorResponseVO(HttpStatus.CONFLICT.value(), "数据已存在或关联冲突"));
    }

    /**
     * 上传文件超限：413（上限文案动态读取并格式化为可读单位，避免出现 524288000B 这种原始字节数）
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponseVO> handleMaxUpload(MaxUploadSizeExceededException e) {
        var max = multipartProperties.getMaxFileSize();
        String readable = max.toGigabytes() >= 1 ? max.toGigabytes() + "GB" : max.toMegabytes() + "MB";
        return ResponseEntity.status(UPLOAD_TOO_LARGE).body(new ErrorResponseVO(UPLOAD_TOO_LARGE,
                "文件超过大小限制（上限 " + readable + "）"));
    }

    /**
     * 大模型 API 调用失败：502。
     * 原始 message 可能含 base URL、密钥片段或内网拓扑，绝不能直接回前端；
     * 详情只写服务端日志（带堆栈），用户凭 requestId 让管理员定位。
     */
    @ExceptionHandler(NonTransientAiException.class)
    public ResponseEntity<ErrorResponseVO> handleAiError(NonTransientAiException e) {
        log.error("大模型接口调用失败（requestId={}）：{}", org.slf4j.MDC.get("requestId"), e.getMessage(), e);
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(new ErrorResponseVO(AI_UPSTREAM, "大模型服务暂时不可用，请稍后重试"));
    }

    /**
     * 静态资源不存在（例如已删除的旧页面）应返回 404，不要被兜底成 500
     */
    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<ErrorResponseVO> handleNoResource(Exception e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponseVO(NOT_FOUND, "页面不存在或已下线"));
    }

    /**
     * 兜底：500（必须把异常打进日志，否则排查时无迹可循）
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponseVO> handleOther(Exception e) {
        log.error("未处理异常：{}", e.getMessage(), e);
        // 响应头带 requestId：用户报错时把它贴过来，就能查到对应日志与审计行
        return ResponseEntity.internalServerError()
                .header("X-Request-Id", org.slf4j.MDC.get("requestId") == null ? "" : org.slf4j.MDC.get("requestId"))
                .body(new ErrorResponseVO(INTERNAL, "服务内部异常，请稍后重试"));
    }
}
