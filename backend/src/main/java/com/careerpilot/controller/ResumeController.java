package com.careerpilot.controller;

import com.careerpilot.common.ApiResponses;
import com.careerpilot.security.AuthContext;
import com.careerpilot.service.AnalysisService;
import com.careerpilot.service.ResumeImportService;
import com.careerpilot.service.ResumeService;
import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1")
public class ResumeController {
    private final ResumeService resumeService;
    private final ResumeImportService importService;
    private final AnalysisService analysisService;

    public ResumeController(ResumeService resumeService, ResumeImportService importService, AnalysisService analysisService) {
        this.resumeService = resumeService;
        this.importService = importService;
        this.analysisService = analysisService;
    }

    @GetMapping("/workspace")
    public Object workspace(Authentication auth) {
        String owner = AuthContext.owner(auth);
        var workspace = resumeService.workspaceBase(owner);
        workspace.put("import", importService.current(owner));
        analysisService.populateWorkspace(owner, workspace);
        return ApiResponses.ok(workspace);
    }

    @GetMapping("/resumes")
    public Object list(Authentication auth) {
        return ApiResponses.ok(Map.of("items", resumeService.list(AuthContext.owner(auth))));
    }

    @GetMapping("/resumes/{id}")
    public Object detail(Authentication auth, @PathVariable String id) {
        return ApiResponses.ok(resumeService.detail(AuthContext.owner(auth), id));
    }

    @GetMapping("/resumes/{id}/versions/{version}")
    public Object version(Authentication auth, @PathVariable String id, @PathVariable String version) {
        return ApiResponses.ok(resumeService.version(AuthContext.owner(auth), id, version));
    }

    @PostMapping("/resumes")
    public Object create(Authentication auth,
                         @RequestHeader(value = "Idempotency-Key", required = false) String key,
                         @RequestBody JsonNode payload) {
        return ApiResponses.ok(resumeService.create(AuthContext.owner(auth), key, payload));
    }

    @PostMapping("/resumes/{id}/versions")
    public Object update(Authentication auth, @PathVariable String id,
                         @RequestHeader(value = "Idempotency-Key", required = false) String key,
                         @RequestBody JsonNode payload) {
        return ApiResponses.ok(resumeService.update(AuthContext.owner(auth), id, key, payload));
    }

    @DeleteMapping("/resumes/{id}")
    public Object delete(Authentication auth, @PathVariable String id,
                         @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponses.ok(resumeService.delete(AuthContext.owner(auth), id, key));
    }

    @GetMapping("/deletions/{id}")
    public Object deletion(Authentication auth, @PathVariable String id) {
        return ApiResponses.ok(resumeService.deletion(AuthContext.owner(auth), id));
    }
}
