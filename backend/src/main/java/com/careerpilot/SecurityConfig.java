package com.careerpilot;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
public class SecurityConfig {
    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }
    @Bean SecurityFilterChain security(HttpSecurity http, JsonCodec json) throws Exception {
        var csrf = new HttpSessionCsrfTokenRepository();
        csrf.setHeaderName("X-CSRF-TOKEN");
        http.csrf(config -> config.csrfTokenRepository(csrf))
            .authorizeHttpRequests(config -> config.requestMatchers("/api/v1/auth/**", "/api/v1/health").permitAll().anyRequest().authenticated())
            .formLogin(config -> config.disable()).httpBasic(config -> config.disable())
            .exceptionHandling(config -> config.authenticationEntryPoint((req,res,error) -> {
                res.setStatus(401); res.setContentType("application/json;charset=UTF-8");
                res.getWriter().write(json.write(ApiResponses.failure("AUTH_REQUIRED","请先登录。",false)));
            }).accessDeniedHandler((req,res,error) -> {
                res.setStatus(403); res.setContentType("application/json;charset=UTF-8");
                res.getWriter().write(json.write(ApiResponses.failure("ACCESS_DENIED","无权执行操作或会话校验失效，请刷新。",false)));
            }))
            .addFilterBefore(new OriginGuard(json), CsrfFilter.class);
        return http.build();
    }
    private static class OriginGuard extends OncePerRequestFilter {
        private final JsonCodec json;
        OriginGuard(JsonCodec json) { this.json = json; }
        @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
            String origin = request.getHeader("Origin");
            if (!java.util.Set.of("GET","HEAD","OPTIONS").contains(request.getMethod()) && origin != null) {
                try {
                    var uri = java.net.URI.create(origin);
                    String expected = request.getHeader("Host");
                    if (!uri.getRawAuthority().equalsIgnoreCase(expected)) {
                        response.setStatus(403); response.setContentType("application/json;charset=UTF-8");
                        response.getWriter().write(json.write(ApiResponses.failure("ORIGIN_DENIED","请求来源不被允许。",false))); return;
                    }
                } catch (IllegalArgumentException | NullPointerException invalid) {
                    response.setStatus(403); return;
                }
            }
            chain.doFilter(request,response);
        }
    }
}
