package com.hrrag.common;

import lombok.Getter;

/**
 * 业务异常。
 *
 * <p>业务代码中主动抛出，由 {@link GlobalExceptionHandler} 统一转换为 HTTP 200 +
 * 业务错误码的响应体（前端按 code 判断，避免把"业务失败"误判为网络错误）。</p>
 */
@Getter
public class BizException extends RuntimeException {

    private final int code;

    public BizException(ResultCode resultCode) {
        super(resultCode.getMessage());
        this.code = resultCode.getCode();
    }

    public BizException(ResultCode resultCode, String message) {
        super(message);
        this.code = resultCode.getCode();
    }

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    /** 条件成立时抛异常，用于简化参数校验代码 */
    public static void isTrue(boolean condition, ResultCode resultCode) {
        if (condition) {
            throw new BizException(resultCode);
        }
    }

    public static void notNull(Object obj, ResultCode resultCode) {
        if (obj == null) {
            throw new BizException(resultCode);
        }
    }
}
