package com.careerpilot.controller;

import com.careerpilot.common.ApiResponses;
import com.careerpilot.security.AuthContext;
import com.careerpilot.service.ResumeImportService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/resume-imports")
public class ResumeImportController {
    private final ResumeImportService importService;

    public ResumeImportController(ResumeImportService importService) {
        this.importService = importService;
    }

    @PostMapping(consumes = "multipart/form-data")
    public ResponseEntity<?> upload(Authentication auth,
                                    @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                    @RequestParam(required = false) String resumeId,
                                    @RequestPart("file") MultipartFile file) {
        return ResponseEntity.accepted()
                .body(ApiResponses.ok(importService.upload(AuthContext.owner(auth), key, resumeId, file)));
    }

    @GetMapping("/{id}")
    public Object detail(Authentication auth, @PathVariable String id) {
        return ApiResponses.ok(importService.detail(AuthContext.owner(auth), id));
    }

    @PostMapping("/{id}/confirm")
    public Object confirm(Authentication auth, @PathVariable String id,
                          @RequestHeader(value = "Idempotency-Key", required = false) String key,
                          @RequestBody JsonNode payload) {
        return ApiResponses.ok(importService.confirm(AuthContext.owner(auth), id, key, payload));
    }

    @DeleteMapping("/{id}")
    public Object delete(Authentication auth, @PathVariable String id,
                         @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponses.ok(importService.delete(AuthContext.owner(auth), id, key));
    }
}
