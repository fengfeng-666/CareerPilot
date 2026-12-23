package com.careerpilot.controller;

import com.careerpilot.common.ApiResponses;
import com.careerpilot.security.AuthContext;
import com.careerpilot.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class AuthController {
    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    public record Credentials(String username, String password) {}

    @GetMapping("/auth/csrf")
    public Object csrf(HttpServletRequest request) {
        var token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        return ApiResponses.ok(Map.of("token", token.getToken()));
    }

    @PostMapping("/auth/register")
    public Object register(@RequestBody Credentials input) {
        var user = authService.register(input.username(), input.password());
        return ApiResponses.ok(Map.of("id", user.id(), "username", user.username()));
    }

    @PostMapping("/auth/login")
    public Object login(@RequestBody Credentials input, HttpServletRequest request) {
        var user = authService.authenticate(input.username(), input.password());
        if (request.getSession(false) != null) request.changeSessionId();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user.id(), null, List.of()));
        SecurityContextHolder.setContext(context);
        request.getSession(true).setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        return ApiResponses.ok(Map.of("id", user.id(), "username", user.username()));
    }

    @PostMapping("/auth/logout")
    public Object logout(HttpServletRequest request) {
        if (request.getSession(false) != null) request.getSession(false).invalidate();
        SecurityContextHolder.clearContext();
        return ApiResponses.ok(Map.of("loggedOut", true));
    }

    @GetMapping("/me")
    public Object me(Authentication authentication) {
        var user = authService.me(AuthContext.owner(authentication));
        return ApiResponses.ok(Map.of("id", user.id(), "username", user.username()));
    }

    @GetMapping("/health")
    public Object health() {
        return ApiResponses.ok(Map.of("status", "UP"));
    }
}
