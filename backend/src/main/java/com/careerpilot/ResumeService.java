package com.careerpilot;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
public class ResumeService {
    private final JdbcTemplate db;
    private final JsonCodec json;
    private final ResumeSources evidence;
    ResumeService(JdbcTemplate db, JsonCodec json, ResumeSources evidence) { this.db=db; this.json=json; this.evidence=evidence; }
    private String id() { return UUID.randomUUID().toString(); }
    void ownerLock(String owner) {
        if (db.queryForList("SELECT id FROM cp_user WHERE id=? FOR UPDATE",owner).isEmpty()) throw new ApiException(401,"AUTH_REQUIRED","请重新登录。");
    }
    private Map<String,Object> resumeRow(String owner, String id, boolean allowDeleted) {
        var rows = db.queryForList("SELECT * FROM cp_resume WHERE id=? AND owner_id=?",id,owner);
        if (rows.isEmpty()) throw new ApiException(404,"NOT_FOUND","资料不存在。");
        var row = rows.getFirst();
        if (!allowDeleted && Boolean.TRUE.equals(row.get("deleted"))) throw new ApiException(410,"RESOURCE_DELETED","资料已删除。");
        return row;
    }
    private Map<String,Object> versionRow(String resumeId, String versionId) {
        var rows = db.queryForList("SELECT * FROM cp_resume_version WHERE id=? AND resume_id=?",versionId,resumeId);
        if (rows.isEmpty()) throw new ApiException(404,"NOT_FOUND","版本不存在。");
        return rows.getFirst();
    }
    private Map<String,Object> versionView(Map<String,Object> row) {
        return Map.of("id",row.get("id"),"resumeId",row.get("resume_id"),"versionNo",row.get("version_no"),
            "content",json.read((String)row.get("content_json")),"sources",json.read((String)row.get("sources_json")),"createdAt",row.get("created_at"));
    }
    public List<Map<String,Object>> list(String owner) {
        return db.queryForList("SELECT id,current_version_id,row_version FROM cp_resume WHERE owner_id=? AND deleted=FALSE ORDER BY created_at,id",owner)
            .stream().map(row -> Map.<String,Object>of("id",row.get("id"),"currentVersionId",row.get("current_version_id"),"rowVersion",row.get("row_version"))).toList();
    }
    @Transactional(readOnly=true)
    public Map<String,Object> detail(String owner, String id) {
        var row=resumeRow(owner,id,false);
        var versions=db.queryForList("SELECT * FROM cp_resume_version WHERE resume_id=? ORDER BY version_no",id).stream().map(this::versionView).toList();
        return Map.of("id",id,"currentVersionId",row.get("current_version_id"),"rowVersion",row.get("row_version"),"versions",versions);
    }
    @Transactional(readOnly=true)
    public Map<String,Object> version(String owner,String resumeId,String versionId) { resumeRow(owner,resumeId,false); return versionView(versionRow(resumeId,versionId)); }
    private String hash(JsonNode payload) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.write(payload).getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    String replay(String owner,String operation,String key,JsonNode payload) {
        if (key==null || !key.matches("[A-Za-z0-9_.:-]{8,128}")) throw new ApiException(422,"IDEMPOTENCY_KEY_REQUIRED","请提供有效的请求标识。");
        var rows=db.queryForList("SELECT * FROM cp_idempotency WHERE owner_id=? AND operation=? AND request_key=?",owner,operation,key);
        if (rows.isEmpty()) return null;
        var row=rows.getFirst();
        if ("DELETED".equals(row.get("status"))) throw new ApiException(410,"RESOURCE_DELETED","资料已删除，不能重放旧请求。");
        if (!hash(payload).equals(row.get("request_hash"))) throw new ApiException(409,"IDEMPOTENCY_CONFLICT","同一请求标识不能用于不同内容。");
        return (String)row.get("result_id");
    }
    void remember(String owner,String operation,String key,JsonNode payload,String result) {
        db.update("INSERT INTO cp_idempotency(owner_id,operation,request_key,request_hash,result_id,status) VALUES(?,?,?,?,?,?)",owner,operation,key,hash(payload),result,"COMPLETED");
    }
    void validate(JsonNode content) {
        if (content==null || !content.isObject() || !content.path("basic").isObject() || !content.path("basic").path("displayName").isString() || content.path("basic").path("displayName").asString().isBlank()) throw new ApiException(422,"VALIDATION_ERROR","请填写展示名。");
        Set<String> permitted=Set.of("basic","education","skills","projects","experiences","links");
        if (json.write(content).length()>100_000) throw new ApiException(422,"VALIDATION_ERROR","简历内容过大。");
        content.properties().forEach(entry -> { if (!permitted.contains(entry.getKey())) throw new ApiException(422,"VALIDATION_ERROR","简历包含未允许的字段。"); });
        for (String collection:List.of("education","skills","projects","experiences","links")) {
            if (!content.path(collection).isArray() || content.path(collection).size()>50) throw new ApiException(422,"VALIDATION_ERROR","简历集合格式或数量不正确。");
            Set<String> ids=new HashSet<>();
            for (JsonNode entry:content.path(collection)) {
                if (!entry.isObject() || !entry.path("id").isString() || entry.path("id").asString().isBlank() || !ids.add(entry.path("id").asString())) throw new ApiException(422,"VALIDATION_ERROR","条目标识无效或重复。");
                validateEntry(collection,entry);
            }
        }
        validateTree(content);
        var contact=content.path("basic").path("contact");
        if (!contact.isObject()) throw new ApiException(422,"VALIDATION_ERROR","联系方式结构不正确。");
        allowed(content.path("basic"),Set.of("displayName","contact"));
        allowed(contact,Set.of("email","phone"));
        for(String field:List.of("email","phone")) if(!contact.path(field).isMissingNode() && !contact.path(field).isNull() && !contact.path(field).isString()) throw invalid("联系方式字段格式不正确。");
        var email=contact.path("email");
        if (!email.isMissingNode() && !email.isNull() && (!email.isString() || !email.asString().matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))) throw new ApiException(422,"VALIDATION_ERROR","邮箱格式不正确。");
        for (JsonNode link:content.path("links")) if (!link.path("url").asString("").isBlank()) {
            try {
                var uri=java.net.URI.create(link.path("url").asString());
                if (!Set.of("http","https").contains(uri.getScheme()) || uri.getHost()==null) throw new IllegalArgumentException();
            } catch(IllegalArgumentException failure) { throw new ApiException(422,"VALIDATION_ERROR","作品链接仅允许 http 或 https。"); }
        }
    }
    private ApiException invalid(String message) { return new ApiException(422,"VALIDATION_ERROR",message); }
    private void allowed(JsonNode value,Set<String> fields) {
        value.properties().forEach(entry -> { if(!fields.contains(entry.getKey())) throw invalid("条目包含未允许的字段。"); });
    }
    private void validateEntry(String kind,JsonNode entry) {
        Set<String> fields=switch(kind) {
            case "education" -> Set.of("id","school","major","degree","studyStatus","startDate","endDate");
            case "skills" -> Set.of("id","name","selfReportedLevel","practiceDescription");
            case "projects" -> Set.of("id","name","goal","role","technologies","work","outcomes");
            case "experiences" -> Set.of("id","type","organization","role","work","outcomes","startDate","endDate");
            default -> Set.of("id","label","url");
        };
        allowed(entry,fields);
        for(String field:fields) {
            var value=entry.path(field);
            if(Set.of("technologies","outcomes").contains(field)) {
                if(!value.isArray()) throw invalid("技术或成果必须为数组。");
                for(JsonNode text:value) if(!text.isString()) throw invalid("技术或成果必须为文本。");
            } else if(Set.of("startDate","endDate").contains(field)) {
                if(value.isMissingNode() || value.isNull()) continue;
                if(!value.isString()) throw invalid("日期格式不正确。");
                try { java.time.LocalDate.parse(value.asString()); } catch(java.time.format.DateTimeParseException failure) { throw invalid("日期格式不正确。"); }
            } else if(!value.isString()) throw invalid("条目字段必须为文本。");
        }
        if(kind.equals("education") && !Set.of("IN_STUDY","GRADUATED","OTHER","UNKNOWN").contains(entry.path("studyStatus").asString())) throw invalid("就读状态无效。");
        if(entry.path("startDate").isString() && entry.path("endDate").isString() && entry.path("startDate").asString().compareTo(entry.path("endDate").asString())>0) throw invalid("结束日期不能早于开始日期。");
    }
    private void validateTree(JsonNode node) {
        if (node.isString() && node.asString().length()>4000) throw new ApiException(422,"VALIDATION_ERROR","字段不得超过 4000 字。");
        if (node.isArray() && node.size()>50) throw new ApiException(422,"VALIDATION_ERROR","条目数量过多。");
        if (node.isContainer()) node.forEach(this::validateTree);
    }
    private List<Map<String,Object>> sources(JsonNode content) {
        var values=new ArrayList<Map<String,Object>>();
        collect(content,"/content",values); return values;
    }
    private void collect(JsonNode value,String pointer,List<Map<String,Object>> out) {
        if (value.isString() && !value.asString().isBlank() && !pointer.startsWith("/content/basic") && !pointer.endsWith("/id")) {
            out.add(Map.of("id",id(),"originType","USER_INPUT","text",value.asString(),"locator",pointer,"derivedFromSourceIds",List.of()));
        } else if (value.isObject()) value.properties().forEach(entry -> collect(entry.getValue(),pointer+"/"+entry.getKey(),out));
        else if (value.isArray()) for (int i=0;i<value.size();i++) collect(value.get(i),pointer+"/"+i,out);
    }
    @Transactional
    public Map<String,Object> create(String owner,String key,JsonNode payload) {
        ownerLock(owner);
        String previous=replay(owner,"resume-create",key,payload);
        if (previous!=null) { var row=db.queryForList("SELECT resume_id FROM cp_resume_version WHERE id=?",previous); if(row.isEmpty()) throw new ApiException(410,"RESOURCE_DELETED","资料已删除。"); return version(owner,(String)row.getFirst().get("resume_id"),previous); }
        var content=payload.get("content"); validate(content);
        if (!list(owner).isEmpty()) throw new ApiException(409,"RESUME_EXISTS","当前工作区已有简历，请保存新版本。");
        String resumeId=id(), versionId=id(),created=Instant.now().toString();
        db.update("INSERT INTO cp_resume(id,owner_id,current_version_id,row_version,deleted,created_at) VALUES(?,?,?,?,?,?)",resumeId,owner,versionId,1,false,created);
        db.update("INSERT INTO cp_resume_version(id,resume_id,version_no,content_json,sources_json,created_at) VALUES(?,?,?,?,?,?)",versionId,resumeId,1,json.write(content),json.write(sources(content)),created);
        remember(owner,"resume-create",key,payload,versionId);
        return versionView(versionRow(resumeId,versionId));
    }
    @Transactional
    public Map<String,Object> update(String owner,String resumeId,String key,JsonNode payload) {
        ownerLock(owner); var row=resumeRow(owner,resumeId,false);
        String operation="resume-version:"+resumeId, previous=replay(owner,operation,key,payload);
        if(previous!=null) return versionView(versionRow(resumeId,previous));
        var current=versionRow(resumeId,(String)row.get("current_version_id"));
        if (!payload.path("expectedVersion").isInt() || payload.path("expectedVersion").asInt()!=((Number)current.get("version_no")).intValue()) throw new ApiException(409,"VERSION_CONFLICT","简历已有新版本，请核对后重试。");
        var content=payload.get("content"); validate(content);
        String versionId=id(),created=Instant.now().toString(); int next=((Number)current.get("version_no")).intValue()+1;
        var retained=evidence.edited(json.read((String)current.get("content_json")),content,json.read((String)current.get("sources_json")));
        db.update("INSERT INTO cp_resume_version(id,resume_id,version_no,content_json,sources_json,created_at) VALUES(?,?,?,?,?,?)",versionId,resumeId,next,json.write(content),json.write(retained),created);
        db.update("UPDATE cp_resume SET current_version_id=?,row_version=row_version+1 WHERE id=?",versionId,resumeId);
        remember(owner,operation,key,payload,versionId);
        return versionView(versionRow(resumeId,versionId));
    }
    @Transactional
    public Map<String,Object> delete(String owner,String resumeId,String key) {
        ownerLock(owner); var row=resumeRow(owner,resumeId,true);
        JsonNode payload=json.read("{}"); String operation="resume-delete:"+resumeId;
        String previous=replay(owner,operation,key,payload);
        if(previous!=null) return deletion(owner,previous);
        if(Boolean.TRUE.equals(row.get("deleted"))) throw new ApiException(410,"RESOURCE_DELETED","资料已删除。");
        String deletionId=id();
        for (var imported:db.queryForList("SELECT id FROM cp_resume_import WHERE owner_id=? AND deleted=FALSE AND (resume_id=? OR status<>'CONFIRMED')",owner,resumeId))
            ResumeImportService.erase(db,owner,(String)imported.get("id"));
        db.update("UPDATE cp_idempotency SET status='DELETED',result_id=NULL WHERE owner_id=? AND (operation=? OR operation=?)",owner,"resume-create","resume-version:"+resumeId);
        db.update("DELETE FROM cp_resume_version WHERE resume_id=?",resumeId);
        db.update("UPDATE cp_resume SET current_version_id=NULL,deleted=TRUE,row_version=row_version+1 WHERE id=?",resumeId);
        db.update("INSERT INTO cp_deletion(id,owner_id,resume_id,status,created_at) VALUES(?,?,?,?,?)",deletionId,owner,resumeId,"COMPLETED",Instant.now().toString());
        remember(owner,operation,key,payload,deletionId);
        return deletion(owner,deletionId);
    }
    public Map<String,Object> deletion(String owner,String id) {
        var rows=db.queryForList("SELECT id,status FROM cp_deletion WHERE id=? AND owner_id=?",id,owner);
        if(rows.isEmpty()) throw new ApiException(404,"NOT_FOUND","删除记录不存在。");
        var row=rows.getFirst(); var result=new LinkedHashMap<String,Object>();
        result.put("id",row.get("id")); result.put("status",row.get("status")); result.put("safeMessage",null); return result;
    }
    public Map<String,Object> workspace(String owner) {
        var result=new LinkedHashMap<String,Object>();
        var items=list(owner);
        if(!items.isEmpty()) {
            var detail=detail(owner,(String)items.getFirst().get("id"));
            result.put("resume",Map.of("id",detail.get("id"),"currentVersionId",detail.get("currentVersionId"),"rowVersion",detail.get("rowVersion")));
            result.put("versions",detail.get("versions"));
        } else { result.put("resume",null); result.put("versions",List.of()); }
        result.put("tasks",List.of());
        for(String name:List.of("import","profile","clarification","catalog","recommendation","selection","deletion")) result.put(name,null);
        result.put("capabilities",Map.of("resume",true,"modelConfig",true,"analysis",false,"resumeImport",true));
        return result;
    }
    /** Called inside the import confirmation's user-locked transaction. */
    Map<String,Object> saveImported(String owner,String resumeId,JsonNode content,JsonNode payload,List<Map<String,Object>> sources) {
        validate(content);
        String versionId=id(),created=Instant.now().toString();
        int next=1;
        if(resumeId==null) {
            if(!list(owner).isEmpty()) throw new ApiException(409,"RESUME_EXISTS","已有简历，请重新导入到当前简历。");
            if(!payload.path("expectedVersion").isMissingNode() && !payload.path("expectedVersion").isNull())
                throw new ApiException(409,"VERSION_CONFLICT","导入目标已变化，请重新导入。");
            resumeId=id();
            db.update("INSERT INTO cp_resume(id,owner_id,current_version_id,row_version,deleted,created_at) VALUES(?,?,?,?,?,?)",resumeId,owner,versionId,1,false,created);
        } else {
            var row=resumeRow(owner,resumeId,false);
            var current=versionRow(resumeId,(String)row.get("current_version_id"));
            int version=((Number)current.get("version_no")).intValue();
            if(!payload.path("expectedVersion").isInt() || payload.path("expectedVersion").asInt()!=version)
                throw new ApiException(409,"VERSION_CONFLICT","简历已有新版本，请核对后重试。");
            next=version+1;
            db.update("UPDATE cp_resume SET current_version_id=?,row_version=row_version+1 WHERE id=?",versionId,resumeId);
        }
        db.update("INSERT INTO cp_resume_version(id,resume_id,version_no,content_json,sources_json,created_at) VALUES(?,?,?,?,?,?)",versionId,resumeId,next,json.write(content),json.write(sources),created);
        return versionView(versionRow(resumeId,versionId));
    }
}
