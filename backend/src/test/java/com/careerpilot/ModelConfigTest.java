package com.careerpilot;

import com.careerpilot.common.ApiException;
import com.careerpilot.common.ApiResponses;
import com.careerpilot.common.JsonCodec;
import com.careerpilot.controller.ModelConfigController;
import com.careerpilot.repository.ModelConfigRepository;
import com.careerpilot.repository.UserRepository;
import com.careerpilot.security.EndpointPolicy;
import com.careerpilot.security.SecretCipher;
import com.careerpilot.service.ModelConfigService;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ModelConfigTest {
    private static final String OWNER = "11111111-1111-1111-1111-111111111111";
    private static final String OTHER = "22222222-2222-2222-2222-222222222222";
    private static final String API_KEY = "fake-model-secret-not-a-real-key";
    private static final String SERVER_KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private AnnotationConfigApplicationContext context;
    private ModelConfigService service;
    private JdbcTemplate db;
    private JsonCodec json;
    private SecretCipher cipher;
    private EndpointPolicy endpoints;
    private MockMvc mvc;

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TestConfiguration {
        @Bean
        DataSource dataSource() {
            var dataSource = new DriverManagerDataSource(
                    "jdbc:h2:mem:model-config-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
            new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(dataSource);
            return dataSource;
        }

        @Bean JdbcTemplate jdbcTemplate(DataSource dataSource) { return new JdbcTemplate(dataSource); }
        @Bean PlatformTransactionManager transactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }
        @Bean JsonCodec jsonCodec() { return new JsonCodec(); }
        @Bean SecretCipher secretCipher() { return new SecretCipher(SERVER_KEY); }
        @Bean EndpointPolicy endpointPolicy() {
            return new EndpointPolicy("api.example.test", host -> new InetAddress[]{publicIp()});
        }
        @Bean ModelConfigRepository modelConfigRepository(JdbcTemplate db) { return new ModelConfigRepository(db); }
        @Bean UserRepository userRepository(JdbcTemplate db) { return new UserRepository(db); }
        @Bean ModelConfigService modelConfigService(ModelConfigRepository configs, UserRepository users,
                                                    JsonCodec json, SecretCipher cipher, EndpointPolicy endpoints) {
            return new ModelConfigService(configs, users, json, cipher, endpoints);
        }
    }

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext(TestConfiguration.class);
        db = context.getBean(JdbcTemplate.class);
        json = context.getBean(JsonCodec.class);
        cipher = context.getBean(SecretCipher.class);
        endpoints = context.getBean(EndpointPolicy.class);
        service = context.getBean(ModelConfigService.class);
        for (String owner : List.of(OWNER, OTHER)) {
            db.update("INSERT INTO cp_user(id,username,password_hash,created_at) VALUES(?,?,?,?)",
                    owner, owner, "unused-test-hash", Instant.now().toString());
        }
        mvc = MockMvcBuilders.standaloneSetup(new ModelConfigController(service))
                .setControllerAdvice(new ApiResponses())
                .defaultResponseCharacterEncoding(StandardCharsets.UTF_8).build();
    }

    @AfterEach
    void tearDown() {
        if (context != null) {
            try {
                db.execute("SHUTDOWN");
            } finally {
                context.close();
            }
        }
    }

    @Test
    void createAndHistoryNeverExposeKeys() throws Exception {
        var auth = UsernamePasswordAuthenticationToken.authenticated(OWNER, null, List.of());
        String body = mvc.perform(post("/api/v1/model-configs").principal(auth)
                        .contentType("application/json").content(json.write(createInput(API_KEY, true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rowVersion").value(1))
                .andExpect(jsonPath("$.data.hasApiKey").value(true))
                .andExpect(jsonPath("$.data.keyHint").value("已配置"))
                .andReturn().getResponse().getContentAsString();
        String id = json.read(body).path("data").path("id").asString();
        String encrypted = encryptedKey(id);
        assertNotEquals(API_KEY, encrypted);
        assertTrue(encrypted.startsWith("v1:"));
        assertEquals(API_KEY, cipher.decrypt(OWNER, id, encrypted));
        assertSafe(body, encrypted);

        String items = mvc.perform(get("/api/v1/model-configs").principal(auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(id))
                .andReturn().getResponse().getContentAsString();
        assertSafe(items, encrypted);
        String versions = mvc.perform(get("/api/v1/model-configs/{id}/versions", id).principal(auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].versionNo").value(1))
                .andExpect(jsonPath("$.data.items[0].config.keyHint").value("已配置"))
                .andReturn().getResponse().getContentAsString();
        assertSafe(versions, encrypted);
        assertEquals(encrypted, db.queryForObject(
                "SELECT encrypted_key FROM cp_model_config_version WHERE config_id=?", String.class, id));
        assertSafe(db.queryForObject(
                "SELECT config_json FROM cp_model_config_version WHERE config_id=?", String.class, id), encrypted);
        assertFalse(createInput(API_KEY, true).toString().contains(API_KEY));
    }

    @Test
    void nullEmptyAndOmittedKeysPreserveCiphertextAcrossUpdates() {
        var created = service.create(OWNER, createInput(API_KEY, true));
        String encrypted = encryptedKey(created.id());
        long version = 1;
        for (String key : new String[]{null, "", "   "}) {
            var update = patchInput(version++);
            update.name = "新名称 " + version;
            update.apiKey = key;
            var saved = service.update(OWNER, created.id(), update);
            assertEquals(version, saved.rowVersion());
            assertTrue(saved.hasApiKey());
            assertEquals("已配置", saved.keyHint());
            assertEquals(encrypted, encryptedKey(created.id()));
        }
        var omitted = patchInput(version);
        omitted.maxRetries = 3;
        service.update(OWNER, created.id(), omitted);
        assertEquals(encrypted, encryptedKey(created.id()));
        var histories = db.queryForList(
                "SELECT encrypted_key FROM cp_model_config_version WHERE config_id=? ORDER BY version_no",
                String.class, created.id());
        assertEquals(5, histories.size());
        histories.forEach(key -> assertEquals(encrypted, key));
        assertEquals(5, service.versions(OWNER, created.id()).size());
    }

    @Test
    void patchHttpContractPreservesKeyWhenNullEmptyOrOmitted() throws Exception {
        var created = service.create(OWNER, createInput(API_KEY, true));
        String encrypted = encryptedKey(created.id());
        var auth = UsernamePasswordAuthenticationToken.authenticated(OWNER, null, List.of());
        List<String> bodies = List.of(
                "{\"expectedRowVersion\":1,\"name\":\"null-key\",\"apiKey\":null}",
                "{\"expectedRowVersion\":2,\"name\":\"empty-key\",\"apiKey\":\"\"}",
                "{\"expectedRowVersion\":3,\"name\":\"omitted-key\"}");
        int version = 1;
        for (String body : bodies) {
            String response = mvc.perform(patch("/api/v1/model-configs/{id}", created.id()).principal(auth)
                            .contentType("application/json").content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.rowVersion").value(++version))
                    .andExpect(jsonPath("$.data.hasApiKey").value(true))
                    .andExpect(jsonPath("$.data.keyHint").value("已配置"))
                    .andReturn().getResponse().getContentAsString();
            assertSafe(response, encrypted);
            assertEquals(encrypted, encryptedKey(created.id()));
        }
        assertEquals(4, service.versions(OWNER, created.id()).size());
    }

    @Test
    void stalePatchAndDeleteReturn409WithoutChangingData() throws Exception {
        var created = service.create(OWNER, createInput(API_KEY, true));
        service.update(OWNER, created.id(), patchInput(1));
        String encrypted = encryptedKey(created.id());
        var auth = UsernamePasswordAuthenticationToken.authenticated(OWNER, null, List.of());
        var stale = patchInput(1);
        stale.apiKey = "replacement-should-not-be-written";
        mvc.perform(patch("/api/v1/model-configs/{id}", created.id()).principal(auth)
                        .contentType("application/json").content(json.write(stale)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ROW_VERSION_CONFLICT"));
        mvc.perform(delete("/api/v1/model-configs/{id}", created.id()).principal(auth)
                        .param("expectedRowVersion", "1"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ROW_VERSION_CONFLICT"));
        for (String invalid : List.of("not-a-version", "9223372036854775808", "0")) {
            mvc.perform(delete("/api/v1/model-configs/{id}", created.id()).principal(auth)
                            .param("expectedRowVersion", invalid))
                    .andExpect(status().is(422))
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        }
        assertEquals(2, service.get(OWNER, created.id()).rowVersion());
        assertEquals(encrypted, encryptedKey(created.id()));
        assertEquals(2, service.versions(OWNER, created.id()).size());
        assertApi(422, "VALIDATION_ERROR", () -> service.update(OWNER, created.id(), new ModelConfigController.Input()));
        assertApi(422, "VALIDATION_ERROR", () -> service.delete(OWNER, created.id(), null));
    }

    @Test
    void concurrentUpdatesWithSameVersionHaveExactlyOneWinner() throws Exception {
        var created = service.create(OWNER, createInput(API_KEY, true));
        String original = encryptedKey(created.id());
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                start.await();
                return updateOutcome(created.id(), "first");
            });
            var second = executor.submit(() -> {
                start.await();
                return updateOutcome(created.id(), "second");
            });
            start.countDown();
            var outcomes = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertEquals(1, outcomes.stream().filter("updated"::equals).count());
            assertEquals(1, outcomes.stream().filter("conflict"::equals).count());
        }
        assertEquals(2, service.get(OWNER, created.id()).rowVersion());
        assertEquals(2, service.versions(OWNER, created.id()).size());
        assertEquals(original, encryptedKey(created.id()));
    }

    @Test
    void replacementAndExplicitClearAreVersioned() {
        var created = service.create(OWNER, createInput(API_KEY, true));
        String initial = encryptedKey(created.id());
        var replace = patchInput(1);
        replace.apiKey = "fake-replacement-secret";
        service.update(OWNER, created.id(), replace);
        String replacement = encryptedKey(created.id());
        assertNotEquals(initial, replacement);
        assertEquals(replace.apiKey, cipher.decrypt(OWNER, created.id(), replacement));

        var clear = patchInput(2);
        clear.clearApiKey = true;
        assertApi(422, "VALIDATION_ERROR", () -> service.update(OWNER, created.id(), clear));
        assertEquals(replacement, encryptedKey(created.id()));
        clear.enabled = false;
        clear.apiKey = "conflicting-new-secret";
        assertApi(422, "VALIDATION_ERROR", () -> service.update(OWNER, created.id(), clear));
        clear.apiKey = "";
        var cleared = service.update(OWNER, created.id(), clear);
        assertFalse(cleared.hasApiKey());
        assertFalse(cleared.enabled());
        assertEquals("未配置", cleared.keyHint());
        assertNull(encryptedKey(created.id()));
        var versions = db.queryForList("SELECT encrypted_key FROM cp_model_config_version "
                + "WHERE config_id=? ORDER BY version_no", String.class, created.id());
        assertEquals(3, versions.size());
        assertEquals(initial, versions.get(0));
        assertEquals(replacement, versions.get(1));
        assertNull(versions.get(2));
        assertFalse(service.versions(OWNER, created.id()).getFirst().config().hasApiKey());
    }

    @Test
    void allResourceOperationsAreOwnerScopedAndDeleteRemovesHistory() throws Exception {
        var created = service.create(OWNER, createInput(API_KEY, true));
        assertTrue(service.list(OTHER).isEmpty());
        assertApi(404, "MODEL_CONFIG_NOT_FOUND", () -> service.get(OTHER, created.id()));
        assertApi(404, "MODEL_CONFIG_NOT_FOUND", () -> service.update(OTHER, created.id(), patchInput(99)));
        assertApi(404, "MODEL_CONFIG_NOT_FOUND", () -> service.delete(OTHER, created.id(), 99L));
        assertApi(404, "MODEL_CONFIG_NOT_FOUND", () -> service.versions(OTHER, created.id()));
        var auth = UsernamePasswordAuthenticationToken.authenticated(OWNER, null, List.of());
        mvc.perform(delete("/api/v1/model-configs/{id}", created.id()).principal(auth)
                        .param("expectedRowVersion", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deleted").value(true));
        assertApi(404, "MODEL_CONFIG_NOT_FOUND", () -> service.get(OWNER, created.id()));
        assertApi(404, "MODEL_CONFIG_NOT_FOUND", () -> service.versions(OWNER, created.id()));
        assertEquals(0, db.queryForObject(
                "SELECT COUNT(*) FROM cp_model_config_version WHERE config_id=?", Integer.class, created.id()));
    }

    @Test
    void missingOrInvalidServerKeyFailsClosedButDoesNotPreventPreservingOrClearing() {
        var created = service.create(OWNER, createInput(API_KEY, true));
        String original = encryptedKey(created.id());
        for (String serverKey : List.of("", "invalid-base64", Base64.getEncoder().encodeToString(new byte[16]))) {
            var unavailable = serviceWithKey(serverKey);
            assertApi(503, "MODEL_KEY_UNAVAILABLE", () -> unavailable.create(OWNER, createInput(API_KEY, false)));
            var replace = patchInput(1);
            replace.apiKey = "fake-new-key";
            assertApi(503, "MODEL_KEY_UNAVAILABLE", () -> unavailable.update(OWNER, created.id(), replace));
            assertEquals(original, encryptedKey(created.id()));
            assertEquals(1, service.get(OWNER, created.id()).rowVersion());
        }
        var unavailable = serviceWithKey("");
        var preserved = unavailable.update(OWNER, created.id(), patchInput(1));
        assertTrue(preserved.hasApiKey());
        assertEquals(original, encryptedKey(created.id()));
        var clear = patchInput(2);
        clear.enabled = false;
        clear.clearApiKey = true;
        assertFalse(unavailable.update(OWNER, created.id(), clear).hasApiKey());
        assertFalse(unavailable.create(OWNER, createInput(null, false)).hasApiKey());
        assertEquals(2, service.list(OWNER).size());
    }

    @Test
    void historyFailureRollsBackConfigurationWrite() {
        var created = service.create(OWNER, createInput(API_KEY, true));
        String original = encryptedKey(created.id());
        db.update("INSERT INTO cp_model_config_version(id,config_id,owner_id,version_no,config_json,created_at)"
                        + " VALUES(?,?,?,?,?,?)",
                UUID.randomUUID().toString(), created.id(), OWNER, 2L, json.write(created), Instant.now().toString());
        var update = patchInput(1);
        update.name = "必须回滚";
        update.apiKey = "fake-replacement-key";
        assertThrows(DataIntegrityViolationException.class, () -> service.update(OWNER, created.id(), update));
        assertEquals(created, service.get(OWNER, created.id()));
        assertEquals(original, encryptedKey(created.id()));
    }

    @Test
    void encryptionUsesFreshNonceAndBindsBothOwnerAndConfig() {
        String encrypted = cipher.encrypt(OWNER, "config-a", API_KEY);
        assertNotEquals(encrypted, cipher.encrypt(OWNER, "config-a", API_KEY));
        assertApi(503, "MODEL_KEY_UNAVAILABLE", () -> cipher.decrypt(OTHER, "config-a", encrypted));
        assertApi(503, "MODEL_KEY_UNAVAILABLE", () -> cipher.decrypt(OWNER, "config-b", encrypted));
        byte[] payload = Base64.getDecoder().decode(encrypted.substring(3));
        assertEquals(12 + API_KEY.length() + 16, payload.length);
        payload[payload.length - 1] ^= 1;
        String tampered = "v1:" + Base64.getEncoder().encodeToString(payload);
        assertApi(503, "MODEL_KEY_UNAVAILABLE", () -> cipher.decrypt(OWNER, "config-a", tampered));
    }

    @Test
    void providerLengthsRangesAndEnabledKeyAreValidated() {
        var input = createInput(null, true);
        assertApi(422, "VALIDATION_ERROR", () -> service.create(OWNER, input));
        input.enabled = false;
        input.provider = "UNSUPPORTED";
        assertApi(422, "VALIDATION_ERROR", () -> service.create(OWNER, input));
        input.provider = "OPENAI_COMPATIBLE";
        input.name = "x".repeat(81);
        assertApi(422, "VALIDATION_ERROR", () -> service.create(OWNER, input));
        input.name = "valid";
        input.modelName = "x".repeat(101);
        assertApi(422, "VALIDATION_ERROR", () -> service.create(OWNER, input));
        input.modelName = "test-model";
        input.baseUrl = "https://api.example.test/" + "x".repeat(500);
        ApiException tooLong = assertThrows(ApiException.class, () -> service.create(OWNER, input));
        assertEquals(422, tooLong.status());
        assertEquals("baseUrl 最多 500 字符。", tooLong.getMessage());
        input.baseUrl = "  \u0016\t ";
        ApiException blankUrl = assertThrows(ApiException.class, () -> service.create(OWNER, input));
        assertEquals(422, blankUrl.status());
        assertEquals("baseUrl 不能为空。", blankUrl.getMessage());
        input.baseUrl = "https://api.example.test/\u001fv1";
        ApiException embeddedControl = assertThrows(ApiException.class, () -> service.create(OWNER, input));
        assertEquals(422, embeddedControl.status());
        assertTrue(embeddedControl.getMessage().contains("不可见控制字符"));
        input.baseUrl = "\u0016\thttps://api.example.test/v1\u007f\u200b ";
        input.name = "\u0016测试模型\t";
        input.modelName = " \uFEFFtest-model\r\n";
        input.apiKey = "x".repeat(4097);
        assertApi(422, "VALIDATION_ERROR", () -> service.create(OWNER, input));
        input.apiKey = "key\nnot-valid";
        assertApi(422, "VALIDATION_ERROR", () -> service.create(OWNER, input));
        input.apiKey = null;
        for (int timeout : new int[]{4, 121}) {
            input.timeoutSeconds = timeout;
            assertApi(422, "VALIDATION_ERROR", () -> service.create(OWNER, input));
        }
        input.timeoutSeconds = 5;
        for (int retries : new int[]{-1, 4}) {
            input.maxRetries = retries;
            assertApi(422, "VALIDATION_ERROR", () -> service.create(OWNER, input));
        }
        input.maxRetries = 0;
        var trimmed = service.create(OWNER, input);
        assertFalse(trimmed.hasApiKey());
        assertEquals("测试模型", trimmed.name());
        assertEquals("https://api.example.test/v1", trimmed.baseUrl());
        assertEquals("test-model", trimmed.modelName());
        input.timeoutSeconds = 120;
        input.maxRetries = 3;
        assertEquals(120, service.create(OWNER, input).timeoutSeconds());
    }

    @Test
    void endpointsRequireExactAllowlistHttpsAndSafePathWithoutNetwork() {
        assertEquals("https://api.example.test/v1", endpoints.validate("https://API.EXAMPLE.TEST/v1"));
        for (String path : List.of("", "/", "/v1", "/v1/")) {
            assertEquals("https://api.example.test" + path, endpoints.validate("https://api.example.test" + path));
        }
        for (String url : List.of(
                "http://api.example.test/v1", "https://user:pass@api.example.test/v1",
                "https://api.example.test/v1?secret=test", "https://api.example.test/v1#fragment",
                "https://api.example.test/other", "https://api.example.test/%76%31",
                "https://api.example.test/v1/../", "https://api.example.test.evil.test/v1",
                "https://sub.api.example.test/v1", "https://api.example.test./v1",
                "https://127.0.0.1/v1", "https://2130706433/v1", "https://127.1/v1",
                "https://0x7f000001/v1", "https://[::1]/v1", "https://localhost/v1",
                "https://metadata.google.internal/v1", "https://api.example.test:0/v1")) {
            assertApi(422, "MODEL_ENDPOINT_NOT_ALLOWED", () -> endpoints.validate(url));
        }
        assertApi(503, "MODEL_ALLOWED_HOSTS_UNAVAILABLE",
                () -> new EndpointPolicy("", host -> new InetAddress[]{publicIp()}).validate("https://api.example.test/v1"));
        assertApi(503, "MODEL_ALLOWED_HOSTS_UNAVAILABLE",
                () -> new EndpointPolicy("api.example.test,*.example.test", host -> new InetAddress[]{publicIp()})
                        .validate("https://api.example.test/v1"));
        var unresolved = new EndpointPolicy("api.example.test", host -> { throw new UnknownHostException(); });
        assertApi(422, "MODEL_ENDPOINT_NOT_ALLOWED", () -> unresolved.validate("https://api.example.test/v1"));
    }

    @Test
    void everyDnsResultMustBePublicIncludingIpv6AndMappedAddresses() throws Exception {
        byte[] mapped = new byte[16];
        mapped[10] = (byte) 255;
        mapped[11] = (byte) 255;
        mapped[12] = 8;
        mapped[13] = 8;
        mapped[14] = 8;
        mapped[15] = 8;
        byte[] uniqueLocal = new byte[16];
        uniqueLocal[0] = (byte) 253;
        uniqueLocal[15] = 1;
        byte[] loopback = new byte[16];
        loopback[15] = 1;
        byte[] linkLocal = new byte[16];
        linkLocal[0] = (byte) 254;
        linkLocal[1] = (byte) 128;
        byte[] multicast = new byte[16];
        multicast[0] = (byte) 255;
        var blocked = List.of(
                ipv4(127, 0, 0, 1), ipv4(10, 0, 0, 1), ipv4(172, 16, 0, 1), ipv4(192, 168, 0, 1),
                ipv4(169, 254, 169, 254), ipv4(100, 100, 100, 200), ipv4(168, 63, 129, 16),
                ipv4(0, 0, 0, 0), ipv4(224, 0, 0, 1), ipv4(198, 18, 0, 1),
                Inet6Address.getByAddress(null, mapped, -1), Inet6Address.getByAddress(null, uniqueLocal, -1),
                Inet6Address.getByAddress(null, loopback, -1), Inet6Address.getByAddress(null, linkLocal, -1),
                Inet6Address.getByAddress(null, multicast, -1));
        for (InetAddress address : blocked) {
            var policy = new EndpointPolicy("api.example.test", host -> new InetAddress[]{publicIp(), address});
            assertApi(422, "MODEL_ENDPOINT_NOT_ALLOWED", () -> policy.validate("https://api.example.test/v1"));
        }
        byte[] global = new byte[16];
        global[0] = 32;
        global[1] = 1;
        global[2] = 72;
        global[3] = 96;
        global[15] = 1;
        var publicV6 = Inet6Address.getByAddress(null, global, -1);
        var policy = new EndpointPolicy("api.example.test", host -> new InetAddress[]{publicIp(), publicV6});
        assertEquals("https://api.example.test/v1", policy.validate("https://api.example.test/v1"));
        var empty = new EndpointPolicy("api.example.test", host -> new InetAddress[0]);
        assertApi(422, "MODEL_ENDPOINT_NOT_ALLOWED", () -> empty.validate("https://api.example.test/v1"));
    }

    private static ModelConfigController.Input createInput(String apiKey, boolean enabled) {
        var input = new ModelConfigController.Input();
        input.name = "测试模型";
        input.provider = "OPENAI_COMPATIBLE";
        input.baseUrl = "https://api.example.test/v1";
        input.modelName = "test-model";
        input.timeoutSeconds = 30;
        input.maxRetries = 1;
        input.enabled = enabled;
        input.apiKey = apiKey;
        return input;
    }

    private static ModelConfigController.Input patchInput(long version) {
        var input = new ModelConfigController.Input();
        input.expectedRowVersion = version;
        return input;
    }

    private String encryptedKey(String id) {
        return db.queryForObject("SELECT encrypted_key FROM cp_model_config WHERE id=? AND owner_id=?",
                String.class, id, OWNER);
    }

    private ModelConfigService serviceWithKey(String configuredKey) {
        String beanName = "modelConfigService-" + UUID.randomUUID();
        var configs = context.getBean(ModelConfigRepository.class);
        var users = context.getBean(UserRepository.class);
        context.registerBean(beanName, ModelConfigService.class,
                () -> new ModelConfigService(configs, users, json, new SecretCipher(configuredKey), endpoints));
        return context.getBean(beanName, ModelConfigService.class);
    }

    private String updateOutcome(String id, String name) {
        var input = patchInput(1);
        input.name = name;
        try {
            service.update(OWNER, id, input);
            return "updated";
        } catch (ApiException failure) {
            assertEquals(409, failure.status());
            assertEquals("ROW_VERSION_CONFLICT", failure.code());
            return "conflict";
        }
    }

    private static InetAddress publicIp() throws UnknownHostException {
        return ipv4(8, 8, 8, 8);
    }

    private static InetAddress ipv4(int a, int b, int c, int d) throws UnknownHostException {
        return InetAddress.getByAddress(new byte[]{(byte) a, (byte) b, (byte) c, (byte) d});
    }

    private static void assertApi(int status, String code, Runnable action) {
        ApiException failure = assertThrows(ApiException.class, action::run);
        assertEquals(status, failure.status());
        assertEquals(code, failure.code());
    }

    private static void assertSafe(String response, String encrypted) {
        assertNotNull(response);
        assertFalse(response.contains(API_KEY));
        assertFalse(response.contains(encrypted));
        assertFalse(response.contains("encryptedKey"));
        assertFalse(response.contains("encrypted_key"));
        assertFalse(response.contains("\"apiKey\""));
    }
}
