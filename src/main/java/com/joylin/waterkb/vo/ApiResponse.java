package com.joylin.waterkb.vo;

/**
 * 统一 HTTP 响应体：所有接口返回同一结构（下载/导出等二进制接口除外）。
 * 业务代码一律用静态工厂创建，不直接 new。
 */
public record ApiResponse<T>(
        /** 业务状态码（200 成功；4xx/5xx 对应错误类型），与 HTTP 状态码语义一致 */
        int status,
        /** 响应提示文案：成功时为 "ok" 或业务提示，失败时为错误说明 */
        String message,
        /** 业务数据：成功时承载实际返回值，失败时为 null */
        T data) {

    /** 成功响应（带数据） */
    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(200, "ok", data);
    }

    /** 成功响应（只带提示文案，无数据） */
    public static <T> ApiResponse<T> success(String message) {
        return new ApiResponse<>(200, message, null);
    }

    /** 成功响应（带提示文案和数据） */
    public static <T> ApiResponse<T> success(String message, T data) {
        return new ApiResponse<>(200, message, data);
    }

    /** 失败响应（业务码 + 错误说明） */
    public static <T> ApiResponse<T> error(int status, String message) {
        return new ApiResponse<>(status, message, null);
    }
}
