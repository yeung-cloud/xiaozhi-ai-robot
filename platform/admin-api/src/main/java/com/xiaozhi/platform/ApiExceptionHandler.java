package com.xiaozhi.platform;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    @Override
    protected ResponseEntity<Object> createResponseEntity(
            Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return new ResponseEntity<>(ApiError.from(status), headers, status);
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiError> known(ApiException error) {
        return ResponseEntity.status(error.status).body(new ApiError(error.code, error.getMessage()));
    }

    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    ResponseEntity<ApiError> denied() {
        return ResponseEntity.status(403).body(new ApiError("FORBIDDEN", "权限不足"));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> unexpected(Exception exception) {
        // Never echo exception text, raw request data or database details.
        logger.error("Unhandled API exception: " + exception.getClass().getName());
        return ResponseEntity.internalServerError().body(ApiError.from(HttpStatus.INTERNAL_SERVER_ERROR));
    }
}
