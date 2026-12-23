package com.careerpilot;

import com.careerpilot.common.JsonCodec;
import com.careerpilot.pdf.ResumeSources;
import com.careerpilot.repository.*;
import com.careerpilot.security.EndpointPolicy;
import com.careerpilot.security.SecretCipher;
import com.careerpilot.service.*;
import java.net.InetAddress;
import java.sql.DriverManager;
import java.util.*;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;

class PostgresIntegrationTest {
    @Test
    void connectsToRealPostgreSqlAndExecutesFullBusinessLifecycle() throws Exception {
        String url = System.getenv().getOrDefault("PG_TEST_URL", "jdbc:postgresql://127.0.0.1:5432/careerpilot");
        String user = System.getenv().getOrDefault("PG_TEST_USER", "careerpilot");
        String pass = System.getenv().getOrDefault("PG_TEST_PASSWORD", "careerpilot");

        boolean reachable = false;
        try (var conn = DriverManager.getConnection(url, user, pass)) {
            reachable = conn.isValid(2);
        } catch (Exception ignored) {
            reachable = false;
        }
        Assumptions.assumeTrue(reachable, "Local PostgreSQL database is not reachable; skipping live PG test.");

        var ds = new DriverManagerDataSource(url, user, pass);
        new ResourceDatabasePopulator(new ClassPathResource("schema-postgresql.sql")).execute(ds);

        var db = new JdbcTemplate(ds);
        var json = new JsonCodec();
        var userRepo = new UserRepository(db);
        var idempRepo = new IdempotencyRepository(db);
        var resumeRepo = new ResumeRepository(db);
        var importRepo = new ResumeImportRepository(db);
        var modelRepo = new ModelConfigRepository(db);
        var analysisRepo = new AnalysisRepository(db);

        var idempService = new IdempotencyService(idempRepo, json);
        var authService = new AuthService(userRepo, new BCryptPasswordEncoder());
        var resumeService = new ResumeService(resumeRepo, importRepo, analysisRepo, idempService, authService, json, new ResumeSources(json));
        var serverKey = Base64.getEncoder().encodeToString(new byte[32]);
        var modelService = new ModelConfigService(modelRepo, userRepo, json, new SecretCipher(serverKey),
                new EndpointPolicy("api.openai.com", host -> new InetAddress[]{InetAddress.getByAddress(new byte[]{8, 8, 8, 8})}));
        var analysisService = new AnalysisService(analysisRepo, resumeRepo, resumeService, idempService,
                modelService, json, "http://127.0.0.1:8090");

        String username = "pg_" + UUID.randomUUID().toString().substring(0, 8);
        var createdUser = authService.register(username, "postgres-pass-1234");
        assertEquals(username, authService.authenticate(username, "postgres-pass-1234").username());

        var content = Map.of(
                "basic", Map.of("displayName", "PostgreSQL 测试同学", "contact", Map.of("email", "pg@example.com")),
                "education", List.of(),
                "skills", List.of(Map.of("id", UUID.randomUUID().toString(), "name", "PostgreSQL",
                        "selfReportedLevel", "熟悉", "practiceDescription", "完成真实业务库建模与索引优化")),
                "projects", List.of(),
                "experiences", List.of(),
                "links", List.of()
        );
        var saved = resumeService.create(createdUser.id(), UUID.randomUUID().toString(),
                json.read(json.write(Map.of("content", content))));
        String resumeId = (String) saved.get("resumeId");
        String versionId = (String) saved.get("id");
        assertEquals(1, saved.get("versionNo"));

        // Consent and create an analysis task in real PostgreSQL
        analysisService.consent(createdUser.id(), UUID.randomUUID().toString(),
                json.read(json.write(Map.of("noticeVersion", AnalysisService.NOTICE_VERSION))));
        var task = analysisService.createTask(createdUser.id(), UUID.randomUUID().toString(),
                json.read(json.write(Map.of("type", "FULL_ANALYSIS", "resumeVersionId", versionId))));
        assertEquals("QUEUED", task.get("status"));

        // Cleanup test user data
        var deletion = resumeService.delete(createdUser.id(), resumeId, UUID.randomUUID().toString());
        assertEquals("COMPLETED", deletion.get("status"));
        db.update("DELETE FROM cp_analysis_consent WHERE owner_id=?", createdUser.id());
        db.update("DELETE FROM cp_deletion WHERE owner_id=?", createdUser.id());
        db.update("DELETE FROM cp_idempotency WHERE owner_id=?", createdUser.id());
        db.update("DELETE FROM cp_resume WHERE owner_id=?", createdUser.id());
        db.update("DELETE FROM cp_user WHERE id=?", createdUser.id());
    }
}
