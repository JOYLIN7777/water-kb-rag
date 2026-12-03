package com.joylin.waterkb.vo;

/**
 * 统一接口响应体。
 * @param <T> 数据区类型
 */
public class Response<T> {

    public static final int SUCCESS_CODE = 200;

    public static final int COMMON_ERROR_CODE = 500;

    private int status;

    private String message;

    private T data;

    private Response() {
    }

    public static <T> Response<T> success(T data) {
        return new Response<T>().status(SUCCESS_CODE).message("ok").data(data);
    }

    public static <T> Response<T> success(String message) {
        return new Response<T>().status(SUCCESS_CODE).message(message);
    }

    public static <T> Response<T> success(String message, T data) {
        return new Response<T>().status(SUCCESS_CODE).message(message).data(data);
    }

    public static <T> Response<T> error(int status, String message) {
        return new Response<T>().status(status).message(message);
    }

    public static <T> Response<T> of(int status, String message, T data) {
        return new Response<T>().status(status).message(message).data(data);
    }

    public int getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }

    public T getData() {
        return data;
    }

    public Response<T> status(int status) {
        this.status = status;
        return this;
    }

    public Response<T> message(String message) {
        this.message = message;
        return this;
    }

    public Response<T> data(T data) {
        this.data = data;
        return this;
    }
}
