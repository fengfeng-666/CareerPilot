package com.careerpilot.security;

import com.careerpilot.common.ApiResponses;
import com.careerpilot.common.JsonCodec;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
public class SecurityConfig {
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain security(
            HttpSecurity http,
            JsonCodec json,
            GatewaySignature gatewaySignature,
            @Value("${careerpilot.ai-service.internal-token:careerpilot-internal-dev-token}") String internalToken) throws Exception {
        var csrf = new HttpSessionCsrfTokenRepository();
        csrf.setHeaderName("X-CSRF-TOKEN");
        http.csrf(config -> config
                        .csrfTokenRepository(csrf)
                        .ignoringRequestMatchers("/internal/v1/**"))
                .authorizeHttpRequests(config -> config
                        .requestMatchers("/api/v1/auth/**", "/api/v1/health").permitAll()
                        .requestMatchers("/internal/v1/**").hasRole("INTERNAL_AI")
                        .anyRequest().authenticated())
                .formLogin(config -> config.disable())
                .httpBasic(config -> config.disable())
                .exceptionHandling(config -> config
                        .authenticationEntryPoint((req, res, error) -> {
                            res.setStatus(401);
                            res.setContentType("application/json;charset=UTF-8");
                            res.getWriter().write(json.write(ApiResponses.failure("AUTH_REQUIRED", "请先登录。", false)));
                        })
                        .accessDeniedHandler((req, res, error) -> {
                            res.setStatus(403);
                            res.setContentType("application/json;charset=UTF-8");
                            res.getWriter().write(json.write(ApiResponses.failure("ACCESS_DENIED", "无权执行操作或会话校验失效，请刷新。", false)));
                        }))
                .addFilterBefore(new GatewayGuard(json, gatewaySignature), CsrfFilter.class)
                .addFilterBefore(new InternalTokenGuard(json, internalToken), CsrfFilter.class)
                .addFilterBefore(new OriginGuard(json), CsrfFilter.class);
        return http.build();
    }

    private static final class GatewayGuard extends OncePerRequestFilter {
        private final JsonCodec json;
        private final GatewaySignature signature;

        GatewayGuard(JsonCodec json, GatewaySignature signature) {
            this.json = json;
            this.signature = signature;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws IOException, ServletException {
            String path = request.getRequestURI();
            if (signature.isEnforced() && path.startsWith("/api/v1/") && !path.equals("/api/v1/health")) {
                boolean valid = signature.verify(
                        request.getMethod(),
                        path,
                        request.getHeader(GatewaySignature.HEADER_TIMESTAMP),
                        request.getHeader(GatewaySignature.HEADER_NONCE),
                        request.getHeader(GatewaySignature.HEADER_SIGNATURE)
                );
                if (!valid) {
                    response.setStatus(403);
                    response.setContentType("application/json;charset=UTF-8");
                    response.getWriter().write(json.write(
                            ApiResponses.failure("GATEWAY_SIGNATURE_INVALID", "请求未通过网关签名校验。", false)));
                    return;
                }
            }
            chain.doFilter(request, response);
        }
    }

    private static final class InternalTokenGuard extends OncePerRequestFilter {
        private final JsonCodec json;
        private final byte[] expectedToken;

        InternalTokenGuard(JsonCodec json, String expectedToken) {
            this.json = json;
            this.expectedToken = (expectedToken == null ? "" : expectedToken.trim()).getBytes(StandardCharsets.UTF_8);
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws IOException, ServletException {
            if (request.getRequestURI().startsWith("/internal/v1/")) {
                String provided = request.getHeader("X-Internal-Token");
                if (expectedToken.length == 0 || provided == null
                        || !MessageDigest.isEqual(expectedToken, provided.trim().getBytes(StandardCharsets.UTF_8))) {
                    response.setStatus(401);
                    response.setContentType("application/json;charset=UTF-8");
                    response.getWriter().write(json.write(
                            ApiResponses.failure("INTERNAL_AUTH_REQUIRED", "内部服务认证失败。", false)));
                    return;
                }
                var auth = UsernamePasswordAuthenticationToken.authenticated(
                        "internal-ai", null, List.of(new SimpleGrantedAuthority("ROLE_INTERNAL_AI")));
                SecurityContextHolder.getContext().setAuthentication(auth);
            }
            chain.doFilter(request, response);
        }
    }

    private static final class OriginGuard extends OncePerRequestFilter {
        private final JsonCodec json;

        OriginGuard(JsonCodec json) {
            this.json = json;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws IOException, ServletException {
            String origin = request.getHeader("Origin");
            if (!request.getRequestURI().startsWith("/internal/v1/")
                    && !Set.of("GET", "HEAD", "OPTIONS").contains(request.getMethod())
                    && origin != null) {
                try {
                    var uri = URI.create(origin);
                    String expected = request.getHeader("X-Forwarded-Host");
                    if (expected == null || expected.isBlank()) expected = request.getHeader("Host");
                    if (uri.getRawAuthority() == null || !uri.getRawAuthority().equalsIgnoreCase(expected)) {
                        response.setStatus(403);
                        response.setContentType("application/json;charset=UTF-8");
                        response.getWriter().write(json.write(
                                ApiResponses.failure("ORIGIN_DENIED", "请求来源不被允许。", false)));
                        return;
                    }
                } catch (IllegalArgumentException | NullPointerException invalid) {
                    response.setStatus(403);
                    return;
                }
            }
            chain.doFilter(request, response);
        }
    }
}
