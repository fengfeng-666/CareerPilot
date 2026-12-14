package com.careerpilot;

import java.util.List;
import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1")
public class ResumeController {
    private final ResumeService service;
    private final ResumeImportService imports;
    ResumeController(ResumeService service,ResumeImportService imports) { this.service=service; this.imports=imports; }
    @GetMapping("/workspace") Object workspace(Authentication auth) {
        String owner=AuthController.owner(auth);
        var workspace=service.workspace(owner);
        workspace.put("import",imports.current(owner));
        return ApiResponses.ok(workspace);
    }
    @GetMapping("/resumes") Object list(Authentication auth) { return ApiResponses.ok(Map.of("items",service.list(AuthController.owner(auth)))); }
    @GetMapping("/resumes/{id}") Object detail(Authentication auth,@PathVariable String id) { return ApiResponses.ok(service.detail(AuthController.owner(auth),id)); }
    @GetMapping("/resumes/{id}/versions/{version}") Object version(Authentication auth,@PathVariable String id,@PathVariable String version) { return ApiResponses.ok(service.version(AuthController.owner(auth),id,version)); }
    @PostMapping("/resumes") Object create(Authentication auth,@RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody JsonNode payload) { return ApiResponses.ok(service.create(AuthController.owner(auth),key,payload)); }
    @PostMapping("/resumes/{id}/versions") Object update(Authentication auth,@PathVariable String id,@RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody JsonNode payload) { return ApiResponses.ok(service.update(AuthController.owner(auth),id,key,payload)); }
    @DeleteMapping("/resumes/{id}") Object delete(Authentication auth,@PathVariable String id,@RequestHeader(value="Idempotency-Key",required=false) String key) { return ApiResponses.ok(service.delete(AuthController.owner(auth),id,key)); }
    @GetMapping("/deletions/{id}") Object deletion(Authentication auth,@PathVariable String id) { return ApiResponses.ok(service.deletion(AuthController.owner(auth),id)); }
    @GetMapping("/analysis-tasks") Object tasks(Authentication auth,@RequestParam(required=false) String resumeId) {
        if(resumeId!=null) service.detail(AuthController.owner(auth),resumeId);
        return ApiResponses.ok(Map.of("items",List.of()));
    }
    @PostMapping("/analysis-tasks") Object unavailable() {
        throw new ApiException(501,"CAPABILITY_NOT_IMPLEMENTED","本轮尚未实现导入解析或画像执行器，不会返回模拟成功。");
    }
}
