package com.careerpilot.gateway;

import com.careerpilot.gateway.security.GatewayHmacSigner;
import com.careerpilot.gateway.security.GatewayRateLimiter;
import com.careerpilot.gateway.security.GatewayRequestValidator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.*;

class GatewayValidationTest {
    private final GatewayRequestValidator validator = new GatewayRequestValidator(262_144, 3_145_728);

    @Test
    void blocksInternalEndpointsAndPathTraversal() {
        var internal = new MockHttpServletRequest("GET", "/internal/v1/tasks/123/evidence");
        assertEquals("INTERNAL_PATH_BLOCKED", validator.validate(internal).orElseThrow().code());

        var traversal = new MockHttpServletRequest("GET", "/api/v1/../internal/v1/tasks");
        assertEquals("PATH_TRAVERSAL_BLOCKED", validator.validate(traversal).orElseThrow().code());

        var encodedTraversal = new MockHttpServletRequest("GET", "/api/v1/%2e%2e/secret");
        assertEquals("PATH_TRAVERSAL_BLOCKED", validator.validate(encodedTraversal).orElseThrow().code());

        var unknown = new MockHttpServletRequest("GET", "/admin/metrics");
        assertEquals("GATEWAY_ROUTE_NOT_FOUND", validator.validate(unknown).orElseThrow().code());
    }

    @Test
    void enforcesCsrfMediaTypeIdempotencyAndBodySizeOnWrites() {
        var missingCsrf = new MockHttpServletRequest("POST", "/api/v1/resumes");
        missingCsrf.setContentType("application/json");
        assertEquals("CSRF_TOKEN_MISSING", validator.validate(missingCsrf).orElseThrow().code());

        var badKey = new MockHttpServletRequest("POST", "/api/v1/resumes");
        badKey.setContentType("application/json");
        badKey.addHeader("X-CSRF-TOKEN", "valid-csrf-token");
        badKey.addHeader("Idempotency-Key", "bad key!");
        assertEquals("INVALID_IDEMPOTENCY_KEY", validator.validate(badKey).orElseThrow().code());

        var badUploadMime = new MockHttpServletRequest("POST", "/api/v1/resume-imports");
        badUploadMime.setContentType("application/json");
        badUploadMime.addHeader("X-CSRF-TOKEN", "valid-csrf-token");
        assertEquals("UNSUPPORTED_MEDIA_TYPE", validator.validate(badUploadMime).orElseThrow().code());

        var validPost = new MockHttpServletRequest("POST", "/api/v1/resumes");
        validPost.setContentType("application/json");
        validPost.addHeader("X-CSRF-TOKEN", "valid-csrf-token");
        validPost.addHeader("Idempotency-Key", "req-key-12345678");
        assertTrue(validator.validate(validPost).isEmpty());
    }

    @Test
    void rateLimiterEnforcesPerClientWindow() {
        var limiter = new GatewayRateLimiter(3, Clock.fixed(Instant.parse("2026-12-22T10:00:00Z"), ZoneOffset.UTC));
        assertTrue(limiter.allow("127.0.0.1"));
        assertTrue(limiter.allow("127.0.0.1"));
        assertTrue(limiter.allow("127.0.0.1"));
        assertFalse(limiter.allow("127.0.0.1"));
        assertTrue(limiter.allow("10.0.0.2"));
    }

    @Test
    void hmacSignerProducesDeterministicVerificationSignature() {
        var signer = new GatewayHmacSigner("super-secret-gateway-key");
        assertTrue(signer.isEnabled());
        var signed = signer.signRequest("POST", "/api/v1/resumes");
        String recomputed = GatewayHmacSigner.compute(
                "super-secret-gateway-key", "POST", "/api/v1/resumes", signed.timestamp(), signed.nonce());
        assertEquals(recomputed, signed.signature());
    }
}
