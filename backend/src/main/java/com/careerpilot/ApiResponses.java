package com.careerpilot;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.converter.HttpMessageNotReadableException;

@RestControllerAdvice
public class ApiResponses {
    public static Map<String,Object> ok(Object data) { return Map.of("data", data, "requestId", UUID.randomUUID().toString()); }
    public static Map<String,Object> failure(String code, String message, boolean retryable) {
        return Map.of("error", Map.of("code",code,"message",message,"retryable",retryable),"requestId",UUID.randomUUID().toString());
    }
    @ExceptionHandler(ApiException.class)
    ResponseEntity<?> api(ApiException failure) { return ResponseEntity.status(failure.status()).body(failure(failure.code(), failure.getMessage(), false)); }
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<?> malformed() { return ResponseEntity.badRequest().body(failure("VALIDATION_ERROR","请求格式不正确。",false)); }
    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<?> conflict() { return ResponseEntity.status(409).body(failure("CONFLICT","数据已变化，请重新核对。",false)); }
    @ExceptionHandler(Exception.class)
    ResponseEntity<?> unexpected() { return ResponseEntity.internalServerError().body(failure("INTERNAL_ERROR","服务暂时不可用。",true)); }
}
