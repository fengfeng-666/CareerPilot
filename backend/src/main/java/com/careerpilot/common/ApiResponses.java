package com.careerpilot.common;

import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@RestControllerAdvice
public class ApiResponses {
    public static Map<String, Object> ok(Object data) {
        return Map.of("data", data, "requestId", UUID.randomUUID().toString());
    }

    public static Map<String, Object> failure(String code, String message, boolean retryable) {
        return Map.of(
                "error", Map.of("code", code, "message", message, "retryable", retryable),
                "requestId", UUID.randomUUID().toString()
        );
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<?> api(ApiException failure) {
        return ResponseEntity.status(failure.status()).body(failure(failure.code(), failure.getMessage(), false));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<?> malformed() {
        return ResponseEntity.badRequest().body(failure("VALIDATION_ERROR", "请求格式不正确。", false));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<?> conflict() {
        return ResponseEntity.status(409).body(failure("CONFLICT", "数据已变化，请重新核对。", false));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<?> tooLarge() {
        return ResponseEntity.status(413).body(failure("FILE_TOO_LARGE", "PDF 文件不得超过 2MB。", false));
    }

    @ExceptionHandler({MultipartException.class, MissingServletRequestPartException.class, MissingServletRequestParameterException.class})
    public ResponseEntity<?> multipart() {
        return ResponseEntity.badRequest().body(failure("FILE_REQUIRED", "请提交有效的 PDF 文件。", false));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<?> mediaType() {
        return ResponseEntity.status(415).body(failure("UNSUPPORTED_MEDIA_TYPE", "请使用 multipart/form-data 上传 PDF 文件。", false));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> unexpected() {
        return ResponseEntity.internalServerError().body(failure("INTERNAL_ERROR", "服务暂时不可用。", true));
    }
}
