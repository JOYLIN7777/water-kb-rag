package com.joylin.waterkb.vo;

/**
 * 统一错误响应（全局异常处理器与安全组件共用）。
 * 字段名 code/message 与既有前端约定保持一致，改造不改变前端行为。
 */
public record ErrorResponseVO(
        /** 错误码：400 参数错误、401 未登录、403 无权限、409 冲突、413 文件过大、502 模型异常、500 内部错误 */
        int code,
        /** 面向用户的错误说明，前端直接展示此字段 */
        String message) {
}
