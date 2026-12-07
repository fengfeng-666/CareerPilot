package com.careerpilot;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class AuthController {
    private final JdbcTemplate db;
    private final PasswordEncoder passwords;
    AuthController(JdbcTemplate db, PasswordEncoder passwords) { this.db = db; this.passwords = passwords; }
    public record Credentials(String username, String password) {}
    @GetMapping("/auth/csrf") Object csrf(HttpServletRequest request) {
        var token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        return ApiResponses.ok(Map.of("token",token.getToken()));
    }
    @PostMapping("/auth/register") Object register(@RequestBody Credentials input) {
        validate(input);
        var username = input.username().trim().toLowerCase(java.util.Locale.ROOT);
        var id = UUID.randomUUID().toString();
        db.update("INSERT INTO cp_user(id,username,password_hash,created_at) VALUES(?,?,?,?)", id, username, passwords.encode(input.password()),Instant.now().toString());
        return ApiResponses.ok(Map.of("id",id,"username",username));
    }
    @PostMapping("/auth/login") Object login(@RequestBody Credentials input, HttpServletRequest request) {
        validate(input);
        var rows = db.queryForList("SELECT id,username,password_hash FROM cp_user WHERE username=?", input.username().trim().toLowerCase(java.util.Locale.ROOT));
        String encoded = rows.isEmpty() ? "$2a$10$uRPTEXD3UZiMLhuWlMbjMO4TFkCpQxJPvG77cIVdzd6yZrt59JR2O" : (String) rows.getFirst().get("password_hash");
        if (!passwords.matches(input.password(),encoded) || rows.isEmpty()) throw new ApiException(401,"AUTH_FAILED","用户名或密码不正确。");
        var user = rows.getFirst();
        if (request.getSession(false) != null) request.changeSessionId();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated((String)user.get("id"),null,java.util.List.of()));
        SecurityContextHolder.setContext(context);
        request.getSession(true).setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,context);
        return ApiResponses.ok(Map.of("id",user.get("id"),"username",user.get("username")));
    }
    @PostMapping("/auth/logout") Object logout(HttpServletRequest request) {
        if (request.getSession(false) != null) request.getSession(false).invalidate();
        SecurityContextHolder.clearContext(); return ApiResponses.ok(Map.of("loggedOut",true));
    }
    @GetMapping("/me") Object me(Authentication authentication) {
        var rows = db.queryForList("SELECT id,username FROM cp_user WHERE id=?", owner(authentication));
        if (rows.isEmpty()) throw new ApiException(401,"AUTH_REQUIRED","请重新登录。");
        var user=rows.getFirst(); return ApiResponses.ok(Map.of("id",user.get("id"),"username",user.get("username")));
    }
    @GetMapping("/health") Object health() { return ApiResponses.ok(Map.of("status","UP")); }
    static String owner(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || "anonymousUser".equals(authentication.getName())) throw new ApiException(401,"AUTH_REQUIRED","请先登录。");
        return authentication.getName();
    }
    private void validate(Credentials input) {
        if (input.username() == null || !input.username().matches("[A-Za-z0-9_-]{3,40}") || input.password() == null || input.password().length() < 10 || input.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) throw new ApiException(422,"VALIDATION_ERROR","用户名需 3–40 位字母数字或下划线；密码需 10–72 字节。");
    }
}
