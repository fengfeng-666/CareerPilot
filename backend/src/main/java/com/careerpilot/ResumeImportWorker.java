package com.careerpilot;

import jakarta.annotation.PreDestroy;
import java.sql.Blob;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@EnableScheduling
@ConditionalOnProperty(name="careerpilot.resume-import.worker-enabled",havingValue="true",matchIfMissing=true)
public class ResumeImportWorker {
    private final JdbcTemplate db;
    private final JsonCodec json;
    private final ResumeService resumes;
    private final PdfExtractionProcess extractor;
    private final ResumeDraftParser parser;
    private final TransactionTemplate tx;
    // No unbounded queue or replacement threads for a stuck parser.
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,
        new SynchronousQueue<>(), task -> { var thread=new Thread(task,"resume-pdf-parser"); thread.setDaemon(true); return thread; });
    record Work(String id,String owner,String execution,byte[] bytes) {}
    ResumeImportWorker(JdbcTemplate db,JsonCodec json,ResumeService resumes,PdfExtractionProcess extractor,
        ResumeDraftParser parser,PlatformTransactionManager manager) {
        this.db=db; this.json=json; this.resumes=resumes; this.extractor=extractor; this.parser=parser; this.tx=new TransactionTemplate(manager);
    }
    @Scheduled(fixedDelay=1000,initialDelay=1000)
    public void poll() {
        // All state transitions use the same user-row lock as confirmation/deletion.
        String now=Instant.now().toString();
        for(var row:db.queryForList("SELECT id,owner_id FROM cp_resume_import WHERE deleted=FALSE AND status<>'CONFIRMED' AND (expires_at<? OR (status='PARSING' AND deadline<?)) LIMIT 50",now,now)) {
            tx.executeWithoutResult(status -> {
                String owner=(String)row.get("owner_id"),id=(String)row.get("id");
                resumes.ownerLock(owner);
                var live=db.queryForList("SELECT status,expires_at,deadline,deleted FROM cp_resume_import WHERE id=?",id).getFirst();
                if(Boolean.TRUE.equals(live.get("deleted")) || "CONFIRMED".equals(live.get("status"))) return;
                if(Instant.parse((String)live.get("expires_at")).isBefore(Instant.now())) ResumeImportService.erase(db,owner,id);
                else if("PARSING".equals(live.get("status")) && Instant.parse((String)live.get("deadline")).isBefore(Instant.now()))
                    db.update("UPDATE cp_resume_import SET status='FAILED',row_version=row_version+1,file_bytes=NULL,safe_message=?,execution_id=NULL,deadline=NULL WHERE id=?",
                        "PDF 解析超时或执行已中断，请重新上传或手工填写。",id);
            });
        }
        for(var row:db.queryForList("SELECT id,owner_id FROM cp_resume_import WHERE status='UPLOADED' AND deleted=FALSE ORDER BY created_at LIMIT 2")) {
            try { executor.execute(() -> run((String)row.get("owner_id"),(String)row.get("id"))); }
            catch(RejectedExecutionException full) { break; }
        }
    }
    void run(String owner,String id) {
        Work work=tx.execute(status -> {
            resumes.ownerLock(owner);
            var rows=db.queryForList("SELECT status,deleted,expires_at,file_bytes FROM cp_resume_import WHERE id=? AND owner_id=?",id,owner);
            if(rows.isEmpty()) return null;
            var row=rows.getFirst();
            if(Boolean.TRUE.equals(row.get("deleted")) || !"UPLOADED".equals(row.get("status"))) return null;
            if(Instant.parse((String)row.get("expires_at")).isBefore(Instant.now())) { ResumeImportService.erase(db,owner,id); return null; }
            byte[] bytes=bytes(row.get("file_bytes"));
            String execution=UUID.randomUUID().toString();
            db.update("UPDATE cp_resume_import SET status='PARSING',row_version=row_version+1,execution_id=?,deadline=? WHERE id=?",
                execution,Instant.now().plusSeconds(30).toString(),id);
            return new Work(id,owner,execution,bytes);
        });
        if(work==null) return;
        try { finish(work,parser.parse(extractor.extract(work.bytes())),null); }
        catch(ApiException failure) { finish(work,null,failure.getMessage()); }
        catch(RuntimeException failure) { finish(work,null,"PDF 无法可靠解析，请更换文件或手工填写。"); }
        // Never log document contents, parser exceptions, filenames or personal data.
    }
    void finish(Work work,ResumeDraftParser.Draft draft,String failure) {
        tx.executeWithoutResult(status -> {
            resumes.ownerLock(work.owner());
            var rows=db.queryForList("SELECT status,deleted,execution_id,deadline,expires_at FROM cp_resume_import WHERE id=? AND owner_id=?",work.id(),work.owner());
            if(rows.isEmpty()) return;
            var live=rows.getFirst();
            if(Boolean.TRUE.equals(live.get("deleted")) || !"PARSING".equals(live.get("status")) || !work.execution().equals(live.get("execution_id"))) return;
            if(Instant.parse((String)live.get("expires_at")).isBefore(Instant.now())) { ResumeImportService.erase(db,work.owner(),work.id()); return; }
            boolean timeout=Instant.parse((String)live.get("deadline")).isBefore(Instant.now());
            var result=timeout ? null : draft;
            String message=timeout ? "PDF 解析超时，请重新上传或手工填写。" : failure;
            db.update("UPDATE cp_resume_import SET status=?,row_version=row_version+1,file_bytes=NULL,content_json=?,sources_json=?,field_sources_json=?,safe_message=?,execution_id=NULL,deadline=NULL WHERE id=?",
                result==null ? "FAILED" : "READY",result==null ? null : json.write(result.content()),
                result==null ? null : json.write(result.sources()),result==null ? null : json.write(result.fieldSources()),
                result==null ? message : result.message(),work.id());
        });
    }
    private byte[] bytes(Object value) {
        if(value instanceof byte[] bytes) return bytes;
        if(value instanceof Blob blob) {
            try { return blob.getBytes(1,(int)blob.length()); }
            catch(java.sql.SQLException failure) { throw new IllegalStateException("Cannot read private PDF storage"); }
            finally { try { blob.free(); } catch(java.sql.SQLException ignored) {} }
        }
        throw new IllegalStateException("Missing PDF storage");
    }
    @PreDestroy void close() { executor.shutdownNow(); }
}
