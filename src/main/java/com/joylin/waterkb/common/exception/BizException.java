package com.joylin.waterkb.common.exception;

import com.joylin.waterkb.common.ErrorCode;

/**
 * 业务异常：用户输入或业务规则不满足时抛出，携带业务码与面向用户的提示。
 */
public class BizException extends RuntimeException {

    private final int code;

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static BizException badRequest(String message) {
        return new BizException(ErrorCode.INVALID_ARGUMENT, message);
    }

    public static BizException unauthorized(String message) {
        return new BizException(ErrorCode.UNAUTHORIZED, message);
    }

    public static BizException forbidden(String message) {
        return new BizException(ErrorCode.FORBIDDEN, message);
    }

    public static BizException notFound(String message) {
        return new BizException(ErrorCode.NOT_FOUND, message);
    }

    public static BizException conflict(String message) {
        return new BizException(ErrorCode.CONFLICT, message);
    }

    public static BizException tooManyRequests(String message) {
        return new BizException(ErrorCode.TOO_MANY_REQUESTS, message);
    }
}
