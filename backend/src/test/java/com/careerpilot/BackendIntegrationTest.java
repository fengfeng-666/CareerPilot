package com.careerpilot;

import com.careerpilot.common.JsonCodec;
import com.careerpilot.pdf.PdfTextExtractor;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
    "spring.datasource.url=jdbc:h2:mem:integration;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "careerpilot.model-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "careerpilot.model-allowed-hosts=api.openai.com",
    "careerpilot.ai-service.base-url="
})
class BackendIntegrationTest {
    @LocalServerPort int port;
    @Autowired JsonCodec json;
    record Result(int status, JsonNode body) {}
    final class Client {
        final HttpClient http=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).connectTimeout(Duration.ofSeconds(10)).build();
        String csrf;
        Result call(String method,String path,Object payload,String key) throws Exception {
            var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1"+path)).timeout(Duration.ofSeconds(10));
            if(csrf!=null && !method.equals("GET")) builder.header("X-CSRF-TOKEN",csrf);
            if(key!=null) builder.header("Idempotency-Key",key);
            if(payload!=null) builder.header("Content-Type","application/json");
            builder.method(method,payload==null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.write(payload)));
            var response=http.send(builder.build(),HttpResponse.BodyHandlers.ofString());
            return new Result(response.statusCode(),json.read(response.body()));
        }
        void csrf() throws Exception { csrf=call("GET","/auth/csrf",null,null).body.path("data").path("token").asString(); }
        void registerAndLogin() throws Exception {
            csrf(); String username="test_"+UUID.randomUUID().toString().substring(0,8);
            var credentials=Map.of("username",username,"password","test-password-123");
            assertEquals(200,call("POST","/auth/register",credentials,null).status);
            assertEquals(200,call("POST","/auth/login",credentials,null).status);
            csrf(); assertEquals(200,call("GET","/me",null,null).status);
        }
        Result upload(byte[] bytes,String filename,String key,String resumeId) throws Exception {
            String boundary="CareerPilotBoundary";
            String metadata=resumeId==null ? "" : "--"+boundary+"\r\nContent-Disposition: form-data; name=\"resumeId\"\r\n\r\n"+resumeId+"\r\n";
            String prefix=metadata+"--"+boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\""+filename+"\"\r\nContent-Type: application/pdf\r\n\r\n";
            var body=HttpRequest.BodyPublishers.concat(HttpRequest.BodyPublishers.ofString(prefix),
                HttpRequest.BodyPublishers.ofByteArray(bytes),HttpRequest.BodyPublishers.ofString("\r\n--"+boundary+"--\r\n"));
            var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/resume-imports"))
                .timeout(Duration.ofSeconds(15)).header("Content-Type","multipart/form-data; boundary="+boundary).header("Idempotency-Key",key);
            if(csrf!=null) builder.header("X-CSRF-TOKEN",csrf);
            var response=http.send(builder.POST(body).build(),HttpResponse.BodyHandlers.ofString());
            return new Result(response.statusCode(),json.read(response.body()));
        }
    }
    Map<String,Object> content(String name) { return Map.of("basic",Map.of("displayName",name,"contact",Map.of()),"education",java.util.List.of(),"skills",java.util.List.of(),"projects",java.util.List.of(),"experiences",java.util.List.of(),"links",java.util.List.of()); }
    @Test void requiresSessionAndCsrf() throws Exception {
        var client=new Client();
        assertEquals(401,client.call("GET","/workspace",null,null).status);
        assertEquals(403,client.call("POST","/auth/register",Map.of("username","abc","password","test-password"),null).status);
        client.registerAndLogin();
        client.csrf=null;
        assertEquals(403,client.call("POST","/resumes",Map.of("content",content("缺CSRF")),UUID.randomUUID().toString()).status);
    }
    @Test void persistsVersionsDeduplicatesAndIsolatesOwners() throws Exception {
        var alice=new Client(); alice.registerAndLogin();
        var bob=new Client(); bob.registerAndLogin();
        String key=UUID.randomUUID().toString();
        var payload=Map.of("content",content("合成资料"));
        var created=alice.call("POST","/resumes",payload,key);
        assertEquals(200,created.status);
        String resumeId=created.body.path("data").path("resumeId").asString();
        String versionId=created.body.path("data").path("id").asString();
        assertEquals(versionId,alice.call("POST","/resumes",payload,key).body.path("data").path("id").asString());
        assertEquals(409,alice.call("POST","/resumes",Map.of("content",content("不同内容")),key).status);
        assertEquals(404,bob.call("GET","/resumes/"+resumeId,null,null).status);
        assertEquals(404,bob.call("DELETE","/resumes/"+resumeId,null,UUID.randomUUID().toString()).status);
        assertEquals(200,alice.call("POST","/resumes/"+resumeId+"/versions",Map.of("content",content("第二版"),"expectedVersion",1),UUID.randomUUID().toString()).status);
        assertEquals(409,alice.call("POST","/resumes/"+resumeId+"/versions",Map.of("content",content("冲突"),"expectedVersion",1),UUID.randomUUID().toString()).status);
        var detail=alice.call("GET","/resumes/"+resumeId,null,null);
        assertEquals(2,detail.body.path("data").path("versions").size());
        assertEquals("合成资料",detail.body.path("data").path("versions").get(0).path("content").path("basic").path("displayName").asString());
    }
    @Test void deletesContentAndCannotReplayOldWrites() throws Exception {
        var client=new Client(); client.registerAndLogin(); String key=UUID.randomUUID().toString();
        var payload=Map.of("content",content("需删除"));
        String resumeId=client.call("POST","/resumes",payload,key).body.path("data").path("resumeId").asString();
        var deleted=client.call("DELETE","/resumes/"+resumeId,null,UUID.randomUUID().toString());
        assertEquals(200,deleted.status);
        assertEquals("COMPLETED",deleted.body.path("data").path("status").asString());
        assertEquals(410,client.call("GET","/resumes/"+resumeId,null,null).status);
        assertEquals(410,client.call("POST","/resumes",payload,key).status);
        assertEquals(0,client.call("GET","/resumes",null,null).body.path("data").path("items").size());
    }
    @Test void advertisesUnavailableWorkflowWithoutFakeSuccess() throws Exception {
        var client=new Client(); client.registerAndLogin();
        assertFalse(client.call("GET","/workspace",null,null).body.path("data").path("capabilities").path("analysis").asBoolean());
        assertEquals(501,client.call("POST","/analysis-tasks",Map.of(),UUID.randomUUID().toString()).status);
    }
    @Test void actualMultipartUploadPollAndConfirmPreservesEvidence() throws Exception {
        var alice=new Client();alice.registerAndLogin();
        var bob=new Client();bob.registerAndLogin();
        assertTrue(alice.call("GET","/workspace",null,null).body.path("data").path("capabilities").path("resumeImport").asBoolean());
        byte[] pdf=PdfImportTest.pdf("Name: HTTP Import\nEmail: http@example.com\nSkills\nJava, SQL");
        String uploadKey=UUID.randomUUID().toString();
        var uploaded=alice.upload(pdf,"resume.pdf",uploadKey,null);
        assertEquals(202,uploaded.status);
        String id=uploaded.body.path("data").path("id").asString();
        assertEquals(id,alice.upload(pdf,"resume.pdf",uploadKey,null).body.path("data").path("id").asString());
        assertEquals(404,bob.call("GET","/resume-imports/"+id,null,null).status);
        assertEquals(404,bob.call("DELETE","/resume-imports/"+id,null,UUID.randomUUID().toString()).status);
        JsonNode resource=null;
        long deadline=System.nanoTime()+Duration.ofSeconds(35).toNanos();
        while(System.nanoTime()<deadline) {
            resource=alice.call("GET","/workspace",null,null).body.path("data").path("import");
            if(!java.util.Set.of("UPLOADED","PARSING").contains(resource.path("status").asString())) break;
            Thread.sleep(100);
        }
        assertNotNull(resource);assertEquals("READY",resource.path("status").asString(),json.write(resource));
        assertEquals("HTTP Import",resource.path("content").path("basic").path("displayName").asString());
        var payload=Map.of("content",resource.path("content"),"expectedRowVersion",resource.path("rowVersion").asLong());
        String confirmKey=UUID.randomUUID().toString();
        var saved=alice.call("POST","/resume-imports/"+id+"/confirm",payload,confirmKey);
        assertEquals(200,saved.status);
        String versionId=saved.body.path("data").path("id").asString();
        assertEquals(versionId,alice.call("POST","/resume-imports/"+id+"/confirm",payload,confirmKey).body.path("data").path("id").asString());
        assertTrue(json.write(saved.body.path("data").path("sources")).contains("FILE_EXTRACT"));
        assertEquals(1,alice.call("GET","/workspace",null,null).body.path("data").path("versions").size());
    }
    @Test void uploadRejectsBadFilesAndMissingCsrfWithSafeErrors() throws Exception {
        var client=new Client();client.registerAndLogin();
        assertEquals(422,client.upload("not PDF".getBytes(StandardCharsets.UTF_8),"resume.pdf",UUID.randomUUID().toString(),null).status);
        assertEquals(415,client.upload("%PDF-data".getBytes(StandardCharsets.UTF_8),"file.txt",UUID.randomUUID().toString(),null).status);
        var tooLarge=client.upload(new byte[PdfTextExtractor.MAX_BYTES+1],"large.pdf",UUID.randomUUID().toString(),null);
        assertEquals(413,tooLarge.status);
        assertEquals("FILE_TOO_LARGE",tooLarge.body.path("error").path("code").asString());
        assertEquals(415,client.call("POST","/resume-imports",Map.of(),UUID.randomUUID().toString()).status);
        client.csrf=null;
        assertEquals(403,client.upload(PdfImportTest.pdf("Name: Missing token"),"resume.pdf",UUID.randomUUID().toString(),null).status);
    }
}
