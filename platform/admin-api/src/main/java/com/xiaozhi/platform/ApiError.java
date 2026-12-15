package com.xiaozhi.platform;

import org.springframework.http.HttpStatusCode;

public record ApiError(String code, String message) {
    static ApiError from(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> new ApiError("BAD_REQUEST", "请求参数有误");
            case 404 -> new ApiError("NOT_FOUND", "资源不存在");
            case 405 -> new ApiError("METHOD_NOT_ALLOWED", "请求方法不支持");
            case 406 -> new ApiError("NOT_ACCEPTABLE", "响应格式不支持");
            case 415 -> new ApiError("UNSUPPORTED_MEDIA_TYPE", "请求格式不支持");
            default -> status.is5xxServerError()
                    ? new ApiError("INTERNAL_ERROR", "服务暂时不可用")
                    : new ApiError("REQUEST_REJECTED", "请求被拒绝");
        };
    }
}
