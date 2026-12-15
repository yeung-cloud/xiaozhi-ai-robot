package com.xiaozhi.platform;

public class ApiException extends RuntimeException {
    public final int status;
    public final String code;

    public ApiException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static ApiException unauthorized() {
        return new ApiException(401, "UNAUTHORIZED", "登录信息无效或已过期");
    }
}
