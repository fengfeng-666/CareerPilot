package com.careerpilot.controller;

import com.careerpilot.common.ApiResponses;
import com.careerpilot.service.AnalysisService;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/internal/v1/tasks")
public class InternalAiController {
    private final AnalysisService analysisService;

    public InternalAiController(AnalysisService analysisService) {
        this.analysisService = analysisService;
    }

    @GetMapping("/{taskId}/evidence")
    public Object evidence(@PathVariable String taskId,
                           @RequestHeader("X-Execution-Id") String executionId) {
        return ApiResponses.ok(analysisService.getEvidenceForAi(taskId, executionId));
    }

    @GetMapping("/{taskId}/catalog")
    public Object catalog(@PathVariable String taskId,
                          @RequestHeader("X-Execution-Id") String executionId) {
        return ApiResponses.ok(analysisService.getCatalogForAi(taskId, executionId));
    }

    @PostMapping("/{taskId}/heartbeat")
    public Object heartbeat(@PathVariable String taskId,
                            @RequestHeader("X-Execution-Id") String executionId) {
        return ApiResponses.ok(analysisService.heartbeatFromAi(taskId, executionId));
    }

    @PostMapping("/{taskId}/events")
    public Object events(@PathVariable String taskId, @RequestBody JsonNode payload) {
        return ApiResponses.ok(analysisService.handleAiEvent(taskId, payload));
    }
}
