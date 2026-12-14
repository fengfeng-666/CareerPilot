package com.careerpilot;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/resume-imports")
public class ResumeImportController {
    private final ResumeImportService service;
    ResumeImportController(ResumeImportService service) { this.service=service; }
    @PostMapping(consumes="multipart/form-data")
    ResponseEntity<?> upload(Authentication auth,@RequestHeader(value="Idempotency-Key",required=false) String key,
        @RequestParam(required=false) String resumeId,@RequestPart("file") MultipartFile file) {
        return ResponseEntity.accepted().body(ApiResponses.ok(service.upload(AuthController.owner(auth),key,resumeId,file)));
    }
    @GetMapping("/{id}") Object detail(Authentication auth,@PathVariable String id) { return ApiResponses.ok(service.detail(AuthController.owner(auth),id)); }
    @PostMapping("/{id}/confirm") Object confirm(Authentication auth,@PathVariable String id,
        @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody JsonNode payload) {
        return ApiResponses.ok(service.confirm(AuthController.owner(auth),id,key,payload));
    }
    @DeleteMapping("/{id}") Object delete(Authentication auth,@PathVariable String id,
        @RequestHeader(value="Idempotency-Key",required=false) String key) {
        return ApiResponses.ok(service.delete(AuthController.owner(auth),id,key));
    }
}
