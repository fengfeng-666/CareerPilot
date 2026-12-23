package com.careerpilot.gateway.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class GatewayRequestValidator {
    private static final Set<String> ALLOWED_METHODS = Set.of("GET", "POST", "PATCH", "PUT", "DELETE", "HEAD", "OPTIONS");
    private static final Set<String> MUTATING_METHODS = Set.of("POST", "PATCH", "PUT", "DELETE");

    private final long maxJsonBytes;
    private final long maxUploadBytes;

    public GatewayRequestValidator(
            @Value("${careerpilot.gateway.max-json-bytes:262144}") long maxJsonBytes,
            @Value("${careerpilot.gateway.max-upload-bytes:3145728}") long maxUploadBytes) {
        this.maxJsonBytes = maxJsonBytes;
        this.maxUploadBytes = maxUploadBytes;
    }

    public record ValidationFailure(int status, String code, String message) {}

    public Optional<ValidationFailure> validate(HttpServletRequest request) {
        String method = request.getMethod();
        if (method == null || !ALLOWED_METHODS.contains(method.toUpperCase(Locale.ROOT))) {
            return Optional.of(new ValidationFailure(405, "METHOD_NOT_ALLOWED", "不支持的 HTTP 请求方法。"));
        }

        String rawUri = request.getRequestURI();
        if (rawUri == null || rawUri.isBlank() || hasControlChars(rawUri)) {
            return Optional.of(new ValidationFailure(400, "INVALID_PATH", "请求路径不合法。"));
        }

        String lowerUri = rawUri.toLowerCase(Locale.ROOT);
        if (lowerUri.startsWith("/internal/") || lowerUri.equals("/internal")) {
            return Optional.of(new ValidationFailure(403, "INTERNAL_PATH_BLOCKED", "网关禁止外部访问内部接口。"));
        }
        if (lowerUri.contains("..") || lowerUri.contains("%2e") || lowerUri.contains("%2f") || lowerUri.contains("%5c")
                || rawUri.contains("\\") || rawUri.contains("//")) {
            return Optional.of(new ValidationFailure(400, "PATH_TRAVERSAL_BLOCKED", "请求路径包含非法穿越字符。"));
        }
        if (!rawUri.startsWith("/api/v1/")) {
            return Optional.of(new ValidationFailure(404, "GATEWAY_ROUTE_NOT_FOUND", "网关仅转发 /api/v1/** 业务接口。"));
        }

        String idempotencyKey = request.getHeader("Idempotency-Key");
        if (idempotencyKey != null && !idempotencyKey.matches("[A-Za-z0-9_.:-]{8,128}")) {
            return Optional.of(new ValidationFailure(422, "INVALID_IDEMPOTENCY_KEY", "Idempotency-Key 格式不合法。"));
        }

        boolean isUpload = "POST".equalsIgnoreCase(method) && rawUri.equals("/api/v1/resume-imports");
        long maxBytes = isUpload ? maxUploadBytes : maxJsonBytes;
        long contentLength = request.getContentLengthLong();
        if (contentLength > maxBytes) {
            return Optional.of(new ValidationFailure(413, "PAYLOAD_TOO_LARGE",
                    isUpload ? "上传文件体积超过网关限制（3 MiB）。" : "请求体体积超过网关限制（256 KiB）。"));
        }

        if (MUTATING_METHODS.contains(method.toUpperCase(Locale.ROOT))) {
            String csrf = request.getHeader("X-CSRF-TOKEN");
            if (csrf == null || csrf.isBlank() || hasControlChars(csrf)) {
                return Optional.of(new ValidationFailure(403, "CSRF_TOKEN_MISSING", "写请求缺少有效的 X-CSRF-TOKEN 校验头。"));
            }
            String contentType = request.getContentType();
            if (isUpload) {
                if (contentType == null || !contentType.toLowerCase(Locale.ROOT).startsWith("multipart/form-data")) {
                    return Optional.of(new ValidationFailure(415, "UNSUPPORTED_MEDIA_TYPE", "简历导入接口必须使用 multipart/form-data。"));
                }
            } else if (contentLength > 0 && (contentType == null || !contentType.toLowerCase(Locale.ROOT).startsWith("application/json"))) {
                return Optional.of(new ValidationFailure(415, "UNSUPPORTED_MEDIA_TYPE", "业务写接口必须使用 application/json。"));
            }
        }

        return Optional.empty();
    }

    public long maxBytesFor(HttpServletRequest request) {
        boolean isUpload = "POST".equalsIgnoreCase(request.getMethod())
                && "/api/v1/resume-imports".equals(request.getRequestURI());
        return isUpload ? maxUploadBytes : maxJsonBytes;
    }

    private static boolean hasControlChars(String value) {
        return value.chars().anyMatch(Character::isISOControl);
    }
}
