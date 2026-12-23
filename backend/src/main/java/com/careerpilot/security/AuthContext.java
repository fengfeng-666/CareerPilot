package com.careerpilot.security;

import com.careerpilot.common.ApiException;
import org.springframework.security.core.Authentication;

public final class AuthContext {
    private AuthContext() {}

    public static String owner(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || "anonymousUser".equals(authentication.getName())) {
            throw new ApiException(401, "AUTH_REQUIRED", "请先登录。");
        }
        return authentication.getName();
    }
}
