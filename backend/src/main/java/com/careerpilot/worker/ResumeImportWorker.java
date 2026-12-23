package com.careerpilot.worker;

import com.careerpilot.common.ApiException;
import com.careerpilot.common.JsonCodec;
import com.careerpilot.pdf.PdfExtractionProcess;
import com.careerpilot.pdf.ResumeDraftParser;
import com.careerpilot.repository.ResumeImportRepository;
import com.careerpilot.service.ResumeImportService;
import com.careerpilot.service.ResumeService;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "careerpilot.resume-import.worker-enabled", havingValue = "true", matchIfMissing = true)
public class ResumeImportWorker {
    private final ResumeImportRepository imports;
    private final ResumeImportService importService;
    private final JsonCodec json;
    private final ResumeService resumes;
    private final PdfExtractionProcess extractor;
    private final ResumeDraftParser parser;
    private final TransactionTemplate tx;

    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new SynchronousQueue<>(), task -> {
                var thread = new Thread(task, "resume-pdf-parser");
                thread.setDaemon(true);
                return thread;
            });

    public record Work(String id, String owner, String execution, byte[] bytes) {}

    public ResumeImportWorker(ResumeImportRepository imports, ResumeImportService importService,
                              JsonCodec json, ResumeService resumes, PdfExtractionProcess extractor,
                              ResumeDraftParser parser, PlatformTransactionManager manager) {
        this.imports = imports;
        this.importService = importService;
        this.json = json;
        this.resumes = resumes;
        this.extractor = extractor;
        this.parser = parser;
        this.tx = new TransactionTemplate(manager);
    }

    @Scheduled(fixedDelay = 1000, initialDelay = 1000)
    public void poll() {
        String now = Instant.now().toString();
        for (var row : imports.findExpiredOrTimedOut(now)) {
            tx.executeWithoutResult(status -> {
                String owner = (String) row.get("owner_id"), id = (String) row.get("id");
                resumes.ownerLock(owner);
                var liveOpt = imports.findStateById(id);
                if (liveOpt.isEmpty()) return;
                var live = liveOpt.get();
                if (Boolean.TRUE.equals(live.get("deleted")) || "CONFIRMED".equals(live.get("status"))) return;
                if (Instant.parse((String) live.get("expires_at")).isBefore(Instant.now())) {
                    importService.erase(owner, id);
                } else if ("PARSING".equals(live.get("status"))
                        && Instant.parse((String) live.get("deadline")).isBefore(Instant.now())) {
                    imports.markParsingTimedOut(id, "PDF 解析超时或执行已中断，请重新上传或手工填写。");
                }
            });
        }
        for (var row : imports.findUploadedPending(2)) {
            try {
                executor.execute(() -> run((String) row.get("owner_id"), (String) row.get("id")));
            } catch (RejectedExecutionException full) {
                break;
            }
        }
    }

    public void run(String owner, String id) {
        Work work = tx.execute(status -> {
            resumes.ownerLock(owner);
            var rowOpt = imports.findForClaim(id, owner);
            if (rowOpt.isEmpty()) return null;
            var row = rowOpt.get();
            if (Boolean.TRUE.equals(row.get("deleted")) || !"UPLOADED".equals(row.get("status"))) return null;
            if (Instant.parse((String) row.get("expires_at")).isBefore(Instant.now())) {
                importService.erase(owner, id);
                return null;
            }
            byte[] bytes = ResumeImportRepository.extractBytes(row.get("file_bytes"));
            String execution = UUID.randomUUID().toString();
            imports.markParsing(id, execution, Instant.now().plusSeconds(30).toString());
            return new Work(id, owner, execution, bytes);
        });
        if (work == null) return;
        try {
            finish(work, parser.parse(extractor.extract(work.bytes())), null);
        } catch (ApiException failure) {
            finish(work, null, failure.getMessage());
        } catch (RuntimeException failure) {
            finish(work, null, "PDF 无法可靠解析，请更换文件或手工填写。");
        }
    }

    public void finish(Work work, ResumeDraftParser.Draft draft, String failure) {
        tx.executeWithoutResult(status -> {
            resumes.ownerLock(work.owner());
            var liveOpt = imports.findForFinish(work.id(), work.owner());
            if (liveOpt.isEmpty()) return;
            var live = liveOpt.get();
            if (Boolean.TRUE.equals(live.get("deleted"))
                    || !"PARSING".equals(live.get("status"))
                    || !work.execution().equals(live.get("execution_id"))) {
                return;
            }
            if (Instant.parse((String) live.get("expires_at")).isBefore(Instant.now())) {
                importService.erase(work.owner(), work.id());
                return;
            }
            boolean timeout = Instant.parse((String) live.get("deadline")).isBefore(Instant.now());
            var result = timeout ? null : draft;
            String message = timeout ? "PDF 解析超时，请重新上传或手工填写。" : failure;
            imports.completeParsing(
                    work.id(),
                    result == null ? "FAILED" : "READY",
                    result == null ? null : json.write(result.content()),
                    result == null ? null : json.write(result.sources()),
                    result == null ? null : json.write(result.fieldSources()),
                    result == null ? message : result.message()
            );
        });
    }

    @PreDestroy
    public void close() {
        executor.shutdownNow();
    }
}
