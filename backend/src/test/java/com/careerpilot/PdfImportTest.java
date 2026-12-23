package com.careerpilot;

import com.careerpilot.common.ApiException;
import com.careerpilot.common.JsonCodec;
import com.careerpilot.pdf.PdfExtractionProcess;
import com.careerpilot.pdf.PdfTextExtractor;
import com.careerpilot.pdf.ResumeDraftParser;
import com.careerpilot.pdf.ResumeSources;
import com.careerpilot.repository.ResumeImportRepository;
import com.careerpilot.service.ResumeImportService;
import com.careerpilot.service.ResumeService;
import com.careerpilot.worker.ResumeImportWorker;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.encryption.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.JsonNode;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:pdfimports;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "careerpilot.resume-import.worker-enabled=false"
})
class PdfImportTest {
    @Autowired JdbcTemplate db;
    @Autowired JsonCodec json;
    @Autowired ResumeImportRepository importRepository;
    @Autowired ResumeImportService imports;
    @Autowired ResumeService resumes;
    @Autowired ResumeDraftParser parser;
    @Autowired PdfTextExtractor extractor;
    @Autowired PdfExtractionProcess isolatedExtractor;
    @Autowired ResumeSources sources;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;

    static byte[] pdf(String... pages) throws Exception {
        try(var document=new PDDocument();var out=new ByteArrayOutputStream()) {
            for(String text:pages) {
                var page=new PDPage();document.addPage(page);
                try(var stream=new PDPageContentStream(document,page)) {
                    stream.beginText();
                    stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),11);
                    stream.newLineAtOffset(40,740);
                    for(String line:text.split("\n")) { stream.showText(line);stream.newLineAtOffset(0,-16); }
                    stream.endText();
                }
            }
            document.save(out);return out.toByteArray();
        }
    }
    String owner() {
        String id=UUID.randomUUID().toString();
        db.update("INSERT INTO cp_user(id,username,password_hash,created_at) VALUES(?,?,?,?)",id,"pdf_"+id,"unused",Instant.now().toString());
        return id;
    }
    String key() { return UUID.randomUUID().toString(); }
    MockMultipartFile file(byte[] bytes) { return new MockMultipartFile("file","resume.pdf","application/pdf",bytes); }
    ResumeImportWorker worker() { return new ResumeImportWorker(importRepository,imports,json,resumes,isolatedExtractor,parser,transactions); }
    Map<String,Object> ready(String owner,String resumeId) throws Exception {
        var uploaded=imports.upload(owner,key(),resumeId,file(pdf("Name: Test User\nEmail: test@example.com\nSkills\nJava, Python, SQL\nProject: Search\nGoal: Test project")));
        try(var ignored=new WorkerScope(worker())) { ignored.worker.run(owner,(String)uploaded.get("id")); }
        return imports.detail(owner,(String)uploaded.get("id"));
    }
    record WorkerScope(ResumeImportWorker worker) implements AutoCloseable { public void close() { worker.close(); } }
    JsonNode confirmPayload(Map<String,Object> draft,JsonNode content,Integer version) {
        var map=new LinkedHashMap<String,Object>();map.put("content",content);map.put("expectedRowVersion",draft.get("rowVersion"));
        if(version!=null) map.put("expectedVersion",version);
        return json.read(json.write(map));
    }
    void code(String expected,Runnable action) { assertEquals(expected,assertThrows(ApiException.class,action::run).code()); }

    @Test void extractsActualPdfTextAndPageLocators() throws Exception {
        var extracted=extractor.extract(pdf("Name: Alice\nalice@example.com","Skills\nJava and SQL"));
        assertEquals(2,extracted.pages().size());
        assertTrue(extracted.pages().getFirst().text().contains("Alice"));
        var draft=parser.parse(extracted);
        assertEquals("Alice",draft.content().path("basic").path("displayName").asString());
        assertEquals(2,draft.content().path("skills").size());
        assertTrue(draft.sources().stream().anyMatch(s -> s.get("locator").toString().startsWith("第 2 页")));
        assertFalse(draft.fieldSources().get("/content/basic/displayName").isEmpty());
    }
    @Test void chineseRulesDoNotInventDatesOrSkillsLevels() {
        var extracted=new PdfTextExtractor.Extracted(List.of(new PdfTextExtractor.Page(1,
            "姓名：测试同学\n教育背景\n学校：测试大学\n专业：计算机科学\n学历：本科\n在读\n开始日期：2022-09\n专业技能\nJava、Python\n项目经历\n项目名称：搜索工具\n本人职责：开发\n工作内容：实现查询\n实习经历\n公司：测试公司\n岗位：实习生")),false);
        var draft=parser.parse(extracted);
        var education=draft.content().path("education").get(0);
        assertEquals("计算机科学",education.path("major").asString());
        assertEquals("IN_STUDY",education.path("studyStatus").asString());
        assertTrue(education.path("startDate").isNull());
        assertEquals("",draft.content().path("skills").get(0).path("selfReportedLevel").asString());
        assertEquals("开发",draft.content().path("projects").get(0).path("role").asString());
        assertEquals("实习生",draft.content().path("experiences").get(0).path("role").asString());
        resumes.validate(draft.content());
    }
    @Test void noNameStaysUnknownAndMixedPagesWarn() throws Exception {
        var draft=parser.parse(extractor.extract(pdf("Email: sample@example.com\nSkills\nJava","")));
        assertEquals("",draft.content().path("basic").path("displayName").asString());
        assertTrue(draft.message().contains("图片内容未识别"));
    }
    @Test void rejectsScannedCorruptEncryptedAndOverPageLimit() throws Exception {
        byte[] scanned=pdf("");
        code("PDF_NO_TEXT",() -> extractor.extract(scanned));
        code("PDF_INVALID",() -> extractor.extract("%PDF-broken".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        byte[] encrypted;
        try(var document=new PDDocument();var out=new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.protect(new StandardProtectionPolicy("owner","password",new AccessPermission()));
            document.save(out);encrypted=out.toByteArray();
        }
        code("PDF_ENCRYPTED",() -> extractor.extract(encrypted));
        String[] pages=new String[11];Arrays.fill(pages,"Name: Too many pages");
        byte[] tooMany=pdf(pages);
        code("PDF_PAGE_LIMIT",() -> extractor.extract(tooMany));
    }
    @Test void snippetsNeverSplitUnicodeSurrogatePairs() {
        var draft=parser.parse(new PdfTextExtractor.Extracted(List.of(new PdfTextExtractor.Page(1,"😀".repeat(1100)+"\n姓名：测试")),false));
        for(var source:draft.sources()) {
            String text=(String)source.get("text");
            assertFalse(Character.isHighSurrogate(text.charAt(text.length()-1)));
            assertFalse(Character.isLowSurrogate(text.charAt(0)));
        }
    }
    @Test void rejectsExcessiveExtractedTextInIsolatedJvm() throws Exception {
        byte[] oversized=pdf("A".repeat(PdfTextExtractor.MAX_CHARS+1000));
        code("PDF_TEXT_LIMIT",() -> isolatedExtractor.extract(oversized));
        assertTrue(PdfExtractionProcess.command().contains("-Xmx128m"));
        assertTrue(PdfExtractionProcess.command().contains("-XX:+ExitOnOutOfMemoryError"));
    }
    @Test void actualEmbeddedChinesePdfExtractsAndParses() throws Exception {
        var fontPath=java.nio.file.Path.of("C:/Windows/Fonts/simhei.ttf");
        org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(fontPath),"本机中文测试字体不存在");
        byte[] bytes;
        try(var document=new PDDocument();var out=new ByteArrayOutputStream()) {
            var page=new PDPage();document.addPage(page);
            var font=PDType0Font.load(document,fontPath.toFile());
            try(var stream=new PDPageContentStream(document,page)) {
                stream.beginText();stream.setFont(font,11);stream.newLineAtOffset(40,740);
                for(String line:List.of("姓名：测试同学","教育背景","学校：测试大学","专业：计算机科学","专业技能","熟悉Java，使用Python")) {
                    stream.showText(line);stream.newLineAtOffset(0,-16);
                }
                stream.endText();
            }
            document.save(out);bytes=out.toByteArray();
        }
        var draft=parser.parse(isolatedExtractor.extract(bytes));
        assertEquals("测试同学",draft.content().path("basic").path("displayName").asString());
        assertEquals("测试大学",draft.content().path("education").get(0).path("school").asString());
        assertEquals(2,draft.content().path("skills").size());
    }
    /** Invoked after packaging to exercise the executable Boot JAR without starting a server. */
    public static void main(String[] args) throws Exception {
        var process=new ProcessBuilder(java.nio.file.Path.of(System.getProperty("java.home"),"bin","java").toString(),
            "-Xmx128m","-jar",args[0],"--pdf-extract-worker").redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            try(var input=process.getOutputStream()) { input.write(pdf("Name: Packaged Test\nSkills\nJava")); }
            String output=new String(process.getInputStream().readNBytes(600_001),java.nio.charset.StandardCharsets.UTF_8);
            if(!process.waitFor(25,TimeUnit.SECONDS) || process.exitValue()!=0) throw new AssertionError("Packaged PDF worker failed");
            var json=new JsonCodec();
            var data=json.read(output);
            if(!data.path("pages").get(0).path("text").asString().contains("Packaged Test")) throw new AssertionError("Packaged PDF text missing");
            System.out.println("Packaged PDF worker: PASS");
        } finally { process.destroyForcibly(); }
    }
    @Test void uploadDeduplicatesByBytesAndRejectsWrongInputs() throws Exception {
        String owner=owner(),key=key();var file=file(pdf("Name: File user"));
        var first=imports.upload(owner,key,null,file);
        assertEquals(first.get("id"),imports.upload(owner,key,null,file).get("id"));
        code("IDEMPOTENCY_CONFLICT",() -> imports.upload(owner,key,null,file("%PDF-different".getBytes())));
        code("FILE_REQUIRED",() -> imports.upload(owner,key(),null,file(new byte[0])));
        code("FILE_TOO_LARGE",() -> imports.upload(owner,key(),null,file(new byte[PdfTextExtractor.MAX_BYTES+1])));
        code("PDF_REQUIRED",() -> imports.upload(owner,key(),null,new MockMultipartFile("file","a.txt","text/plain","test".getBytes())));
        code("PDF_INVALID",() -> imports.upload(owner,key(),null,file("not pdf".getBytes())));
        code("IDEMPOTENCY_KEY_REQUIRED",() -> imports.upload(owner,null,null,file));
        code("NOT_FOUND",() -> imports.upload(owner(),key(),"not-owned",file));
    }
    @Test void realWorkerPersistsReadyAndClearsBinaryAndConfirmationIsIdempotent() throws Exception {
        String owner=owner();var draft=ready(owner,null);
        assertEquals("READY",draft.get("status"));
        assertNull(db.queryForObject("SELECT file_bytes FROM cp_resume_import WHERE id=?",Object.class,draft.get("id")));
        var payload=confirmPayload(draft,(JsonNode)draft.get("content"),null);
        String key=key();
        var saved=imports.confirm(owner,(String)draft.get("id"),key,payload);
        assertEquals(saved.get("id"),imports.confirm(owner,(String)draft.get("id"),key,payload).get("id"));
        assertEquals(saved.get("id"),imports.confirm(owner,(String)draft.get("id"),key(),payload).get("id"));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM cp_resume_version WHERE resume_id=?",Integer.class,saved.get("resumeId")));
        assertNull(imports.detail(owner,(String)draft.get("id")).get("content"));
        assertEquals("CONFIRMED",imports.current(owner).get("status"));
    }
    @Test void correctionsAndSubsequentReorderedEditingKeepExactEvidence() throws Exception {
        String owner=owner();var draft=ready(owner,null);
        var edited=((JsonNode)draft.get("content")).deepCopy();
        ((tools.jackson.databind.node.ObjectNode)edited.path("skills").get(0)).put("name","Corrected Java");
        var saved=imports.confirm(owner,(String)draft.get("id"),key(),confirmPayload(draft,edited,null));
        var savedSources=(JsonNode)saved.get("sources");
        var corrected=new ArrayList<JsonNode>();
        savedSources.forEach(s -> { if(s.path("originType").asString().equals("USER_CORRECTION")) corrected.add(s); });
        assertEquals(1,corrected.size());assertFalse(corrected.getFirst().path("derivedFromSourceIds").isEmpty());
        var next=edited.deepCopy();
        var skillArray=(tools.jackson.databind.node.ArrayNode)next.path("skills");
        var first=skillArray.remove(0);skillArray.add(first);
        var updated=resumes.update(owner,(String)saved.get("resumeId"),key(),json.read(json.write(Map.of("content",next,"expectedVersion",1))));
        assertTrue(json.write(updated.get("sources")).contains(corrected.getFirst().path("id").asString()));
    }
    @Test void rejectsStaleRowsAndAppendsToExistingResume() throws Exception {
        String owner=owner();var draft=ready(owner,null);
        var bad=json.read(json.write(Map.of("content",draft.get("content"),"expectedRowVersion",1)));
        code("VERSION_CONFLICT",() -> imports.confirm(owner,(String)draft.get("id"),key(),bad));
        var saved=imports.confirm(owner,(String)draft.get("id"),key(),confirmPayload(draft,(JsonNode)draft.get("content"),null));
        var next=ready(owner,(String)saved.get("resumeId"));
        code("VERSION_CONFLICT",() -> imports.confirm(owner,(String)next.get("id"),key(),confirmPayload(next,(JsonNode)next.get("content"),0)));
        var appended=imports.confirm(owner,(String)next.get("id"),key(),confirmPayload(next,(JsonNode)next.get("content"),1));
        assertEquals(2,appended.get("versionNo"));
    }
    @Test void concurrentConfirmCreatesOnlyOneVersion() throws Exception {
        String owner=owner();var draft=ready(owner,null);
        var payload=confirmPayload(draft,(JsonNode)draft.get("content"),null);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var gate=new CountDownLatch(1);
            Callable<String> submit=() -> { gate.await();return (String)imports.confirm(owner,(String)draft.get("id"),key(),payload).get("id"); };
            var a=pool.submit(submit);var b=pool.submit(submit);gate.countDown();
            assertEquals(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS));
        }
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM cp_resume_version v JOIN cp_resume r ON r.id=v.resume_id WHERE r.owner_id=?",Integer.class,owner));
    }
    @Test void replacementAndDeletionTombstoneUploadsAndNeverRestoreLateResult() throws Exception {
        String owner=owner(),key=key();var file=file(pdf("Name: To delete"));
        var upload=imports.upload(owner,key,null,file);
        String id=(String)upload.get("id");
        code("NOT_FOUND",() -> imports.detail(owner(),id));
        code("NOT_FOUND",() -> imports.delete(owner(),id,key()));
        code("NOT_FOUND",() -> imports.confirm(owner(),id,key(),json.read("{}")));
        String execution=key();
        db.update("UPDATE cp_resume_import SET status='PARSING',execution_id=?,deadline=? WHERE id=?",execution,Instant.now().plusSeconds(30).toString(),id);
        String deleteKey=key();imports.delete(owner,id,deleteKey);
        assertEquals("COMPLETED",imports.delete(owner,id,deleteKey).get("status"));
        try(var scope=new WorkerScope(worker())) {
            scope.worker.finish(new ResumeImportWorker.Work(id,owner,execution,new byte[0]),parser.parse(extractor.extract(file.getBytes())),null);
        }
        code("RESOURCE_DELETED",() -> imports.upload(owner,key,null,file));
        assertNull(imports.current(owner));
        assertNull(db.queryForObject("SELECT file_bytes FROM cp_resume_import WHERE id=?",Object.class,id));
    }
    @Test void deleteResumeClearsRelatedAndPendingImportsAndOldConfirmation() throws Exception {
        String owner=owner(),uploadKey=key();var file=file(pdf("Name: Delete version"));
        var uploaded=imports.upload(owner,uploadKey,null,file);String id=(String)uploaded.get("id");
        try(var scope=new WorkerScope(worker())) { scope.worker.run(owner,id); }
        var draft=imports.detail(owner,id);String confirmKey=key();
        var payload=confirmPayload(draft,(JsonNode)draft.get("content"),null);
        var saved=imports.confirm(owner,id,confirmKey,payload);
        var pending=imports.upload(owner,key(),(String)saved.get("resumeId"),file);
        resumes.delete(owner,(String)saved.get("resumeId"),key());
        code("RESOURCE_DELETED",() -> imports.confirm(owner,id,confirmKey,payload));
        code("RESOURCE_DELETED",() -> imports.upload(owner,uploadKey,null,file));
        code("RESOURCE_DELETED",() -> imports.detail(owner,(String)pending.get("id")));
        assertNull(imports.current(owner));
    }
    @Test void recoveryExpiresDraftsAndFailsTimedOutExecution() throws Exception {
        String owner=owner();var upload=imports.upload(owner,key(),null,file(pdf("Name: Timeout")));
        String id=(String)upload.get("id");
        db.update("UPDATE cp_resume_import SET status='PARSING',execution_id=?,deadline=? WHERE id=?",key(),Instant.now().minusSeconds(60).toString(),id);
        try(var scope=new WorkerScope(worker())) { scope.worker.poll(); }
        assertEquals("FAILED",imports.detail(owner,id).get("status"));
        assertNull(db.queryForObject("SELECT file_bytes FROM cp_resume_import WHERE id=?",Object.class,id));
        db.update("UPDATE cp_resume_import SET expires_at=? WHERE id=?",Instant.now().minusSeconds(1).toString(),id);
        code("IMPORT_EXPIRED",() -> imports.detail(owner,id));
        try(var scope=new WorkerScope(worker())) { scope.worker.poll(); }
        code("RESOURCE_DELETED",() -> imports.detail(owner,id));
    }
    @Test void malformedPdfFailsSafelyAndClearsStoredBytes() {
        String owner=owner();var upload=imports.upload(owner,key(),null,file("%PDF-corrupt".getBytes()));
        String id=(String)upload.get("id");
        try(var scope=new WorkerScope(worker())) { scope.worker.run(owner,id); }
        var draft=imports.detail(owner,id);
        assertEquals("FAILED",draft.get("status"));assertNull(draft.get("content"));
        assertTrue(((String)draft.get("safeMessage")).contains("损坏"));
        assertNull(db.queryForObject("SELECT file_bytes FROM cp_resume_import WHERE id=?",Object.class,id));
    }
}
