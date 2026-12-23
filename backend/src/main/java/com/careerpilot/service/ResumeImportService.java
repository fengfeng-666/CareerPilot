package com.careerpilot.service;

import com.careerpilot.common.ApiException;
import com.careerpilot.common.JsonCodec;
import com.careerpilot.pdf.PdfTextExtractor;
import com.careerpilot.pdf.ResumeSources;
import com.careerpilot.repository.ResumeImportRepository;
import java.io.IOException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;

@Service
public class ResumeImportService {
    private final ResumeImportRepository imports;
    private final IdempotencyService idempotency;
    private final JsonCodec json;
    private final ResumeService resumes;
    private final ResumeSources evidence;

    public ResumeImportService(ResumeImportRepository imports, IdempotencyService idempotency,
                               JsonCodec json, ResumeService resumes, ResumeSources evidence) {
        this.imports = imports;
        this.idempotency = idempotency;
        this.json = json;
        this.resumes = resumes;
        this.evidence = evidence;
    }

    private Map<String, Object> row(String owner, String id) {
        var row = imports.findByIdAndOwner(id, owner)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "导入草稿不存在。"));
        if (Boolean.TRUE.equals(row.get("deleted"))) {
            throw new ApiException(410, "RESOURCE_DELETED", "导入草稿已删除或过期。");
        }
        if (!"CONFIRMED".equals(row.get("status"))
                && Instant.parse((String) row.get("expires_at")).isBefore(Instant.now())) {
            throw new ApiException(410, "IMPORT_EXPIRED", "导入草稿已过期，请重新上传。");
        }
        return row;
    }

    private Map<String, Object> view(Map<String, Object> row) {
        var out = new LinkedHashMap<String, Object>();
        out.put("id", row.get("id"));
        out.put("status", row.get("status"));
        out.put("rowVersion", row.get("row_version"));
        out.put("content", row.get("content_json") == null ? null : json.read((String) row.get("content_json")));
        out.put("sources", row.get("sources_json") == null ? List.of() : json.read((String) row.get("sources_json")));
        out.put("fieldSources", row.get("field_sources_json") == null ? Map.of() : json.read((String) row.get("field_sources_json")));
        out.put("safeMessage", row.get("safe_message"));
        return out;
    }

    public Map<String, Object> detail(String owner, String id) {
        return view(row(owner, id));
    }

    public Map<String, Object> current(String owner) {
        return imports.findCurrentByOwner(owner, Instant.now().toString()).map(this::view).orElse(null);
    }

    @Transactional
    public Map<String, Object> upload(String owner, String key, String resumeId, MultipartFile file) {
        resumes.ownerLock(owner);
        if (file == null || file.isEmpty()) throw new ApiException(422, "FILE_REQUIRED", "请选择非空的 PDF 文件。");
        if (file.getSize() > PdfTextExtractor.MAX_BYTES) throw new ApiException(413, "FILE_TOO_LARGE", "PDF 文件不得超过 2MB。");
        String filename = file.getOriginalFilename(), mime = file.getContentType();
        if (filename == null || !filename.toLowerCase(Locale.ROOT).endsWith(".pdf")
                || (mime != null && !mime.equalsIgnoreCase("application/pdf") && !mime.equalsIgnoreCase("application/octet-stream"))) {
            throw new ApiException(415, "PDF_REQUIRED", "仅支持 PDF 文件。");
        }
        byte[] bytes;
        try (var input = file.getInputStream()) {
            bytes = input.readNBytes(PdfTextExtractor.MAX_BYTES + 1);
        } catch (IOException failure) {
            throw new ApiException(422, "PDF_INVALID", "文件读取失败，请重新上传。");
        }
        if (bytes.length > PdfTextExtractor.MAX_BYTES) throw new ApiException(413, "FILE_TOO_LARGE", "PDF 文件不得超过 2MB。");
        if (bytes.length < 5 || bytes[0] != '%' || bytes[1] != 'P' || bytes[2] != 'D' || bytes[3] != 'F' || bytes[4] != '-') {
            throw new ApiException(422, "PDF_INVALID", "文件内容不是有效的 PDF。");
        }
        var request = new LinkedHashMap<String, Object>();
        request.put("sha256", digest(bytes));
        request.put("resumeId", resumeId);
        var payload = json.read(json.write(request));
        String previous = idempotency.replay(owner, "resume-import-upload", key, payload);
        if (previous != null) return detail(owner, previous);
        if (resumeId != null) resumes.detail(owner, resumeId);
        else if (!resumes.list(owner).isEmpty()) throw new ApiException(409, "RESUME_EXISTS", "已有简历，请刷新后导入到当前简历。");
        for (String oldId : imports.findUnconfirmedActiveIdsByOwner(owner)) {
            erase(owner, oldId);
        }
        String id = UUID.randomUUID().toString();
        String now = Instant.now().toString();
        imports.insertUpload(id, owner, resumeId, bytes, now, Instant.now().plusSeconds(86400).toString());
        idempotency.remember(owner, "resume-import-upload", key, payload, id);
        return detail(owner, id);
    }

    @Transactional
    public Map<String, Object> confirm(String owner, String id, String key, JsonNode payload) {
        resumes.ownerLock(owner);
        var row = row(owner, id);
        String operation = "resume-import-confirm:" + id;
        String previous = idempotency.replay(owner, operation, key, payload);
        if (previous != null) return resumes.version(owner, (String) row.get("resume_id"), previous);
        var content = payload.get("content");
        if ("CONFIRMED".equals(row.get("status"))) {
            var saved = resumes.version(owner, (String) row.get("resume_id"), (String) row.get("confirmed_version_id"));
            if (!saved.get("content").equals(content)) {
                throw new ApiException(409, "VERSION_CONFLICT", "该导入已确认，不能再次提交不同内容。");
            }
            idempotency.remember(owner, operation, key, payload, (String) saved.get("id"));
            return saved;
        }
        if (!"READY".equals(row.get("status"))) {
            throw new ApiException(409, "IMPORT_NOT_READY", "导入尚未就绪，请等待解析或重新上传。");
        }
        if (!payload.path("expectedRowVersion").isIntegralNumber()
                || payload.path("expectedRowVersion").asLong() != ((Number) row.get("row_version")).longValue()) {
            throw new ApiException(409, "VERSION_CONFLICT", "导入草稿已变化，请核对后重试。");
        }
        resumes.validate(content);
        var sources = evidence.imported(json.read((String) row.get("content_json")), content,
                json.read((String) row.get("sources_json")), json.read((String) row.get("field_sources_json")));
        var saved = resumes.saveImported(owner, (String) row.get("resume_id"), content, payload, sources);
        imports.markConfirmed(id, (String) saved.get("resumeId"), (String) saved.get("id"));
        idempotency.remember(owner, operation, key, payload, (String) saved.get("id"));
        return saved;
    }

    @Transactional
    public Map<String, Object> delete(String owner, String id, String key) {
        resumes.ownerLock(owner);
        var found = imports.findByIdAndOwner(id, owner)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "导入草稿不存在。"));
        JsonNode payload = json.read("{}");
        String operation = "resume-import-delete:" + id;
        String previous = idempotency.replay(owner, operation, key, payload);
        if (previous != null) return Map.of("id", previous, "status", "COMPLETED");
        if (Boolean.TRUE.equals(found.get("deleted"))) {
            throw new ApiException(410, "RESOURCE_DELETED", "导入草稿已删除。");
        }
        erase(owner, id);
        idempotency.remember(owner, operation, key, payload, id);
        return Map.of("id", id, "status", "COMPLETED");
    }

    public void erase(String owner, String id) {
        imports.eraseImport(owner, id);
        idempotency.markDeletedForImport(owner, id);
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
