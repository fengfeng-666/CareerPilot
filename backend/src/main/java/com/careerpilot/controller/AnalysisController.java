package com.careerpilot.controller;

import com.careerpilot.common.ApiResponses;
import com.careerpilot.security.AuthContext;
import com.careerpilot.service.AnalysisService;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1")
public class AnalysisController {
    private final AnalysisService analysisService;

    public AnalysisController(AnalysisService analysisService) {
        this.analysisService = analysisService;
    }

    @GetMapping("/analysis-notice")
    public Object notice() {
        return ApiResponses.ok(analysisService.notice());
    }

    @PostMapping("/analysis-consents")
    public Object consent(Authentication auth,
                          @RequestHeader(value = "Idempotency-Key", required = false) String key,
                          @RequestBody JsonNode payload) {
        return ApiResponses.ok(analysisService.consent(AuthContext.owner(auth), key, payload));
    }

    @GetMapping("/analysis-tasks")
    public Object listTasks(Authentication auth, @RequestParam(required = false) String resumeId) {
        return ApiResponses.ok(Map.of("items", analysisService.listTasks(AuthContext.owner(auth), resumeId)));
    }

    @PostMapping("/analysis-tasks")
    public ResponseEntity<?> createTask(Authentication auth,
                                        @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                        @RequestBody JsonNode payload) {
        return ResponseEntity.accepted()
                .body(ApiResponses.ok(analysisService.createTask(AuthContext.owner(auth), key, payload)));
    }

    @GetMapping("/analysis-tasks/{taskId}")
    public Object getTask(Authentication auth, @PathVariable String taskId) {
        return ApiResponses.ok(analysisService.getTask(AuthContext.owner(auth), taskId));
    }

    @PostMapping("/analysis-tasks/{taskId}/cancel")
    public Object cancelTask(Authentication auth, @PathVariable String taskId,
                             @RequestHeader(value = "Idempotency-Key", required = false) String key,
                             @RequestBody(required = false) JsonNode payload) {
        return ApiResponses.ok(analysisService.cancelTask(AuthContext.owner(auth), taskId, key, payload));
    }

    @PostMapping("/analysis-tasks/{taskId}/retry")
    public ResponseEntity<?> retryTask(Authentication auth, @PathVariable String taskId,
                                       @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                       @RequestBody(required = false) JsonNode payload) {
        return ResponseEntity.accepted()
                .body(ApiResponses.ok(analysisService.retryTask(AuthContext.owner(auth), taskId, key, payload)));
    }

    @GetMapping("/analysis-tasks/{taskId}/clarifications/{roundId}")
    public Object getClarification(Authentication auth, @PathVariable String taskId, @PathVariable String roundId) {
        return ApiResponses.ok(analysisService.getClarification(AuthContext.owner(auth), taskId, roundId));
    }

    @PostMapping("/analysis-tasks/{taskId}/clarifications/{roundId}/answers")
    public Object submitAnswers(Authentication auth, @PathVariable String taskId, @PathVariable String roundId,
                                @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                @RequestBody JsonNode payload) {
        return ApiResponses.ok(analysisService.submitClarificationAnswers(AuthContext.owner(auth), taskId, roundId, key, payload));
    }

    @GetMapping("/profiles/{profileVersionId}")
    public Object getProfile(Authentication auth, @PathVariable String profileVersionId) {
        return ApiResponses.ok(analysisService.getProfile(AuthContext.owner(auth), profileVersionId));
    }

    @PostMapping("/profiles/{profileVersionId}/revisions")
    public Object reviseProfile(Authentication auth, @PathVariable String profileVersionId,
                                @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                @RequestBody JsonNode payload) {
        return ApiResponses.ok(analysisService.reviseProfile(AuthContext.owner(auth), profileVersionId, key, payload));
    }

    @PostMapping("/profiles/{profileVersionId}/confirm")
    public Object confirmProfile(Authentication auth, @PathVariable String profileVersionId,
                                 @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                 @RequestBody JsonNode payload) {
        return ApiResponses.ok(analysisService.confirmProfile(AuthContext.owner(auth), profileVersionId, key, payload));
    }

    @GetMapping("/direction-catalog")
    public Object getCatalog(@RequestParam(required = false) String catalogSnapshotId) {
        return ApiResponses.ok(analysisService.getCatalog(catalogSnapshotId));
    }

    @GetMapping("/recommendations/{recommendationId}")
    public Object getRecommendation(Authentication auth, @PathVariable String recommendationId) {
        return ApiResponses.ok(analysisService.getRecommendation(AuthContext.owner(auth), recommendationId));
    }

    @PostMapping("/direction-selections")
    public Object createSelection(Authentication auth,
                                  @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                  @RequestBody JsonNode payload) {
        return ApiResponses.ok(analysisService.createSelection(AuthContext.owner(auth), key, payload));
    }

    @GetMapping("/direction-selections")
    public Object listSelections(Authentication auth) {
        return ApiResponses.ok(Map.of("items", analysisService.listSelections(AuthContext.owner(auth))));
    }
}
