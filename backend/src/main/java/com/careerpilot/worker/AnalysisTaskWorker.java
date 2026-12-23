package com.careerpilot.worker;

import com.careerpilot.common.JsonCodec;
import com.careerpilot.repository.AnalysisRepository;
import com.careerpilot.service.AnalysisService;
import com.careerpilot.service.ResumeService;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnProperty(name = "careerpilot.analysis.worker-enabled", havingValue = "true", matchIfMissing = true)
public class AnalysisTaskWorker {
    private final AnalysisRepository analysis;
    private final AnalysisService analysisService;
    private final ResumeService resumeService;
    private final JsonCodec json;
    private final TransactionTemplate tx;
    private final String aiServiceBaseUrl;
    private final String internalToken;
    private final String callbackBaseUrl;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new SynchronousQueue<>(), task -> {
                var thread = new Thread(task, "analysis-task-dispatcher");
                thread.setDaemon(true);
                return thread;
            });

    public AnalysisTaskWorker(
            AnalysisRepository analysis,
            AnalysisService analysisService,
            ResumeService resumeService,
            JsonCodec json,
            PlatformTransactionManager txManager,
            @Value("${careerpilot.ai-service.base-url:}") String aiServiceBaseUrl,
            @Value("${careerpilot.ai-service.internal-token:careerpilot-internal-dev-token}") String internalToken,
            @Value("${careerpilot.ai-service.callback-base-url:http://127.0.0.1:8080}") String callbackBaseUrl) {
        this.analysis = analysis;
        this.analysisService = analysisService;
        this.resumeService = resumeService;
        this.json = json;
        this.tx = new TransactionTemplate(txManager);
        this.aiServiceBaseUrl = aiServiceBaseUrl == null ? "" : aiServiceBaseUrl.trim().replaceAll("/+$", "");
        this.internalToken = internalToken;
        this.callbackBaseUrl = callbackBaseUrl.trim().replaceAll("/+$", "");
    }

    @Scheduled(fixedDelay = 1500, initialDelay = 1500)
    public void poll() {
        if (aiServiceBaseUrl.isEmpty()) return;
        String now = Instant.now().toString();
        for (var expired : analysis.findExpiredRunningTasks(now)) {
            tx.executeWithoutResult(status -> {
                String owner = (String) expired.get("owner_id");
                String id = (String) expired.get("id");
                resumeService.ownerLock(owner);
                analysis.requeueOrFailExpired(id, Instant.now().toString(), "分析任务执行租约已超时，请重试。");
            });
        }
        for (var queued : analysis.findQueuedTasks(2)) {
            String taskId = (String) queued.get("id");
            String owner = (String) queued.get("owner_id");
            try {
                executor.execute(() -> dispatch(owner, taskId));
            } catch (RejectedExecutionException full) {
                break;
            }
        }
    }

    public void dispatch(String owner, String taskId) {
        record Claimed(String taskId, String owner, String executionId, String step, String taskType) {}
        Claimed claimed = tx.execute(status -> {
            resumeService.ownerLock(owner);
            var taskOpt = analysis.findTaskByIdAndOwner(taskId, owner);
            if (taskOpt.isEmpty()) return null;
            var task = taskOpt.get();
            if (!"QUEUED".equals(task.get("status"))) return null;
            String executionId = UUID.randomUUID().toString();
            String now = Instant.now().toString();
            String lease = Instant.now().plusSeconds(120).toString();
            if (analysis.claimTask(taskId, executionId, lease, now) != 1) return null;
            return new Claimed(taskId, owner, executionId, (String) task.get("step"), (String) task.get("task_type"));
        });
        if (claimed == null) return;

        try {
            var payload = new LinkedHashMap<String, Object>();
            payload.put("taskId", claimed.taskId());
            payload.put("executionId", claimed.executionId());
            payload.put("taskType", claimed.taskType());
            payload.put("step", claimed.step());
            payload.put("callbackBaseUrl", callbackBaseUrl);
            analysisService.resolveRuntimeModelConfig(claimed.owner()).ifPresent(cfg -> {
                var modelMap = new LinkedHashMap<String, Object>();
                modelMap.put("provider", cfg.provider());
                modelMap.put("baseUrl", cfg.baseUrl());
                modelMap.put("modelName", cfg.modelName());
                modelMap.put("apiKey", cfg.apiKey());
                modelMap.put("timeoutSeconds", cfg.timeoutSeconds());
                modelMap.put("maxRetries", cfg.maxRetries());
                payload.put("modelConfig", modelMap);
            });

            var request = HttpRequest.newBuilder(URI.create(aiServiceBaseUrl + "/internal/v1/executions"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .header("X-Internal-Token", internalToken)
                    .POST(HttpRequest.BodyPublishers.ofString(json.write(payload)))
                    .build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 202 && response.statusCode() != 200) {
                failTask(claimed.owner(), claimed.taskId(), "AI_SERVICE_REJECTED",
                        "Python AI 模型服务暂时无法接收任务，请稍后重试。");
            }
        } catch (Exception failure) {
            failTask(claimed.owner(), claimed.taskId(), "AI_SERVICE_UNAVAILABLE",
                    "无法连接 Python AI 模型服务，请确认模型服务已启动后重试。");
        }
    }

    private void failTask(String owner, String taskId, String code, String safeMessage) {
        tx.executeWithoutResult(status -> {
            resumeService.ownerLock(owner);
            analysis.markTaskFailed(taskId, code, safeMessage, Instant.now().toString());
        });
    }

    @PreDestroy
    public void close() {
        executor.shutdownNow();
    }
}
