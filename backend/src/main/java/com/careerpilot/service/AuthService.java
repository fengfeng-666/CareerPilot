package com.careerpilot.service;

import com.careerpilot.common.ApiException;
import com.careerpilot.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private static final String DUMMY_HASH = "$2a$10$uRPTEXD3UZiMLhuWlMbjMO4TFkCpQxJPvG77cIVdzd6yZrt59JR2O";

    private final UserRepository users;
    private final PasswordEncoder passwords;

    public AuthService(UserRepository users, PasswordEncoder passwords) {
        this.users = users;
        this.passwords = passwords;
    }

    public record UserSummary(String id, String username) {}

    @Transactional
    public UserSummary register(String rawUsername, String rawPassword) {
        validate(rawUsername, rawPassword);
        String username = rawUsername.trim().toLowerCase(Locale.ROOT);
        String id = UUID.randomUUID().toString();
        users.insert(id, username, passwords.encode(rawPassword), Instant.now().toString());
        return new UserSummary(id, username);
    }

    @Transactional(readOnly = true)
    public UserSummary authenticate(String rawUsername, String rawPassword) {
        validate(rawUsername, rawPassword);
        String username = rawUsername.trim().toLowerCase(Locale.ROOT);
        var found = users.findByUsername(username);
        String encoded = found.map(row -> (String) row.get("password_hash")).orElse(DUMMY_HASH);
        if (!passwords.matches(rawPassword, encoded) || found.isEmpty()) {
            throw new ApiException(401, "AUTH_FAILED", "用户名或密码不正确。");
        }
        Map<String, Object> user = found.get();
        return new UserSummary((String) user.get("id"), (String) user.get("username"));
    }

    @Transactional(readOnly = true)
    public UserSummary me(String ownerId) {
        var user = users.findSummaryById(ownerId)
                .orElseThrow(() -> new ApiException(401, "AUTH_REQUIRED", "请重新登录。"));
        return new UserSummary((String) user.get("id"), (String) user.get("username"));
    }

    public void lockOwner(String ownerId) {
        if (!users.lockById(ownerId)) {
            throw new ApiException(401, "AUTH_REQUIRED", "请重新登录。");
        }
    }

    private void validate(String username, String password) {
        if (username == null || !username.matches("[A-Za-z0-9_-]{3,40}")
                || password == null || password.length() < 10
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(422, "VALIDATION_ERROR", "用户名需 3–40 位字母数字或下划线；密码需 10–72 字节。");
        }
    }
}
