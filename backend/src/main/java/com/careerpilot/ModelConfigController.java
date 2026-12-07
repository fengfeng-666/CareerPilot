package com.careerpilot;

import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/model-configs")
public class ModelConfigController {
    private final ModelConfigService service;

    ModelConfigController(ModelConfigService service) {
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
    Object list(Authentication authentication) {
        return ApiResponses.ok(Map.of("items", service.list(AuthController.owner(authentication))));
    }

    @GetMapping("/{id}")
    Object get(Authentication authentication, @PathVariable("id") String id) {
        return ApiResponses.ok(service.get(AuthController.owner(authentication), id));
    }

    @PostMapping
    Object create(Authentication authentication, @RequestBody Input input) {
        return ApiResponses.ok(service.create(AuthController.owner(authentication), input));
    }

    @PatchMapping("/{id}")
    Object update(Authentication authentication, @PathVariable("id") String id, @RequestBody Input input) {
        return ApiResponses.ok(service.update(AuthController.owner(authentication), id, input));
    }

    @DeleteMapping("/{id}")
    Object delete(Authentication authentication, @PathVariable("id") String id,
                  @RequestParam(name = "expectedRowVersion", required = false) String expectedRowVersion) {
        String owner = AuthController.owner(authentication);
        service.delete(owner, id, parseVersion(expectedRowVersion));
        return ApiResponses.ok(Map.of("id", id, "deleted", true));
    }

    @GetMapping("/{id}/versions")
    Object versions(Authentication authentication, @PathVariable("id") String id) {
        return ApiResponses.ok(Map.of("items", service.versions(AuthController.owner(authentication), id)));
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
