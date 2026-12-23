package com.careerpilot.controller;

import com.careerpilot.common.ApiException;
import com.careerpilot.common.ApiResponses;
import com.careerpilot.security.AuthContext;
import com.careerpilot.service.ModelConfigService;
import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/model-configs")
public class ModelConfigController {
    private final ModelConfigService service;

    public ModelConfigController(ModelConfigService service) {
        this.service = service;
    }

    // Mutable request DTO, deliberately not a record: never include API keys in toString().
    public static class Input {
        public String name;
        public String provider;
        public String baseUrl;
        public String modelName;
        public Integer timeoutSeconds;
        public Integer maxRetries;
        public Boolean enabled;
        public String apiKey;
        public Boolean clearApiKey;
        public Long expectedRowVersion;

        @Override
        public String toString() {
            return "ModelConfigInput[redacted]";
        }
    }

    @GetMapping
    public Object list(Authentication authentication) {
        return ApiResponses.ok(Map.of("items", service.list(AuthContext.owner(authentication))));
    }

    @GetMapping("/{id}")
    public Object get(Authentication authentication, @PathVariable("id") String id) {
        return ApiResponses.ok(service.get(AuthContext.owner(authentication), id));
    }

    @PostMapping
    public Object create(Authentication authentication, @RequestBody Input input) {
        return ApiResponses.ok(service.create(AuthContext.owner(authentication), input));
    }

    @PatchMapping("/{id}")
    public Object update(Authentication authentication, @PathVariable("id") String id, @RequestBody Input input) {
        return ApiResponses.ok(service.update(AuthContext.owner(authentication), id, input));
    }

    @DeleteMapping("/{id}")
    public Object delete(Authentication authentication, @PathVariable("id") String id,
                         @RequestParam(name = "expectedRowVersion", required = false) String expectedRowVersion) {
        String owner = AuthContext.owner(authentication);
        service.delete(owner, id, parseVersion(expectedRowVersion));
        return ApiResponses.ok(Map.of("id", id, "deleted", true));
    }

    @GetMapping("/{id}/versions")
    public Object versions(Authentication authentication, @PathVariable("id") String id) {
        return ApiResponses.ok(Map.of("items", service.versions(AuthContext.owner(authentication), id)));
    }

    private static Long parseVersion(String value) {
        if (value == null) return null;
        try {
            if (value.length() > 19 || !value.matches("[0-9]+")) throw new NumberFormatException();
            return Long.valueOf(value);
        } catch (NumberFormatException invalid) {
            throw new ApiException(422, "VALIDATION_ERROR", "expectedRowVersion 必须为有效的正整数。");
        }
    }
}
