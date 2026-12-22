package io.github.kkami121.review;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.kkami121.codeanalyzer.json.Json;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
class GithubAppTest {
    private static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:16-alpine");
    private static final String SECRET = UUID.randomUUID().toString();
    private static final String BASE = "a".repeat(40), HEAD = "b".repeat(40), BLOB = "c".repeat(40);
    private static final String SOURCE = "password = 'old-example'\ncursor.execute(\"SELECT * FROM t WHERE id=\" + user)\n"
            + "api_key = 'demo-4d2K9x'\n";
    private static final List<JsonNode> checks = new CopyOnWriteArrayList<>();
    private static final List<JsonNode> comments = new CopyOnWriteArrayList<>();
    private static final List<JsonNode> previous = new CopyOnWriteArrayList<>();
    private static final List<String> errors = new CopyOnWriteArrayList<>();
    private static final AtomicInteger created = new AtomicInteger();
    private static KeyPair keys;
    private static Path pem;
    private static HttpServer server;
    private static volatile String modelBody;
    @LocalServerPort int port;
    @Autowired JdbcTemplate db;
    @Autowired ReviewStore store;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws Exception {
        DB.start();
        keys = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        pem = Files.createTempFile("app-test-", ".pem");
        Files.writeString(pem,"-----BEGIN PRIVATE KEY-----\n" +
                Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/", GithubAppTest::handle);
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        registry.add("spring.datasource.url",DB::getJdbcUrl);
        registry.add("spring.datasource.username",DB::getUsername);
        registry.add("spring.datasource.password",DB::getPassword);
        registry.add("review.key-hashes",()->"a".repeat(64));
        registry.add("review.queue-key",()->"f".repeat(64));
        registry.add("review.github.enabled",()->true);
        registry.add("review.github.app-id",()->"1234");
        registry.add("review.github.webhook-secret",()->SECRET);
        registry.add("review.github.private-key-file",pem::toString);
        registry.add("review.github.api-url",()->url);
        registry.add("review.max-files",()->1);
        registry.add("review.llm.local-url",()->url+"/model");
    }

    @AfterAll static void close(@Autowired org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler scheduler)
            throws Exception {
        var pool = scheduler.getScheduledThreadPoolExecutor();
        scheduler.shutdown();
        pool.awaitTermination(10, TimeUnit.SECONDS);
        server.stop(0);
        Files.deleteIfExists(pem);
        DB.stop();
    }

    private static void handle(HttpExchange exchange) throws IOException {
        Object reply;
        int status = 200;
        try {
            reply = route(exchange);
        } catch (Throwable error) {
            errors.add(exchange.getRequestURI().getPath() + " " + error.getClass().getSimpleName());
            status = 400;
            reply = Map.of();
        }
        if (reply==null) { reply = Map.of(); status = 404; }
        byte[] bytes = Json.write(reply).getBytes(UTF_8);
        exchange.sendResponseHeaders(status,bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static Object file(String data) {
        byte[] raw = data.getBytes(UTF_8);
        return Map.of("type","file","size",raw.length,"encoding","base64",
                "content",Base64.getEncoder().encodeToString(raw));
    }

    private static Object route(HttpExchange exchange) throws Exception {
        String path = exchange.getRequestURI().getPath();
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        String raw = new String(exchange.getRequestBody().readAllBytes(),UTF_8);
        var body = raw.isBlank() ? null : GithubClient.JSON.readTree(raw);
        if (path.equals("/model")) {
            modelBody = raw;
            return Map.of("choices",List.of(Map.of("message",Map.of("content","{\"findings\":[]}"))));
        }
        if (path.startsWith("/app/installations/")) {
            String[] jwt = auth.substring(7).split("\\.");
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(keys.getPublic());
            verifier.update((jwt[0]+"."+jwt[1]).getBytes(UTF_8));
            assertTrue(verifier.verify(Base64.getUrlDecoder().decode(jwt[2])));
            assertEquals("1234",GithubClient.JSON.readTree(Base64.getUrlDecoder().decode(jwt[1])).path("iss").asString());
            assertEquals(1,body.path("repository_ids").size());
            assertEquals(55,body.at("/repository_ids/0").asInt());
            assertEquals("read",body.at("/permissions/contents").asString());
            return Map.of("token","installation-test");
        }
        assertEquals("Bearer installation-test",auth);
        assertTrue(path.startsWith("/repos/demo/project/"));
        if (path.endsWith("/pulls/7")) return pr(HEAD);
        if (path.endsWith("/check-runs")) {
            assertEquals(HEAD,body.path("head_sha").asString());
            return Map.of("id",created.incrementAndGet());
        }
        if (path.contains("/check-runs/")) {
            assertEquals("PATCH",exchange.getRequestMethod());
            checks.add(body);
            return Map.of("id",1);
        }
        if (path.endsWith("/contents/.codeanalyzer.yml")) {
            assertEquals("ref="+BASE,exchange.getRequestURI().getQuery());
            return file("rules:\n  sql-injection: critical\nfailOn: critical\n");
        }
        if (path.endsWith("/files")) {
            return List.of(Map.of("filename","misc.py","additions",1,"sha","d".repeat(40),
                            "patch","@@ -0,0 +1 @@\n+print(1)"),
                    Map.of("filename","src/db.py","additions",2,"sha",BLOB,
                            "patch","@@ -1,0 +2,2 @@\n+cursor.execute(\"SELECT * FROM t WHERE id=\" + user)\n+api_key = 'demo-4d2K9x'"),
                    Map.of("filename","view.tsx","additions",1));
        }
        if (path.endsWith("/git/blobs/"+BLOB)) return file(SOURCE);
        if (path.endsWith("/comments")) return previous.stream().map(row->
                Map.of("user",Map.of("type","Bot"),"body",row.path("body").asString())).toList();
        if (path.endsWith("/reviews")) {
            assertEquals(HEAD,body.path("commit_id").asString());
            assertEquals("COMMENT",body.path("event").asString());
            comments.add(body);
            body.path("comments").forEach(previous::add);
            return Map.of("id",99);
        }
        throw new AssertionError();
    }

    private static Map<String,Object> pr(String head) {
        return Map.of("number",7,"state","open","changed_files",3,
                "base",Map.of("sha",BASE,"repo",Map.of("id",55)),
                "head",Map.of("sha",head,"repo",Map.of("id",55)));
    }

    private String event(long installation, String action, String head) {
        return Json.write(Map.of("installation",Map.of("id",installation),"action",action,
                "repository",Map.of("id",55,"full_name","demo/project"),"pull_request",pr(head)));
    }

    private int deliver(String type, String payload, boolean valid) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(UTF_8),"HmacSHA256"));
        String signature = "sha256="+HexFormat.of().formatHex(mac.doFinal(payload.getBytes(UTF_8)));
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/github/webhook"))
                .header("Content-Type","application/json").header("X-GitHub-Event",type)
                .header("X-Hub-Signature-256",signature)
                .POST(HttpRequest.BodyPublishers.ofString(valid ? payload : payload+" "));
        return HttpClient.newHttpClient().send(builder.build(),HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private int installation(int id, String action) throws Exception {
        return deliver("installation",Json.write(Map.of("action",action,"installation",Map.of("id",id))),true);
    }

    private void waitFor(long installation, String state) throws Exception {
        for (int i=0;i<150;i++) {
            assertTrue(errors.isEmpty(),errors.toString());
            String current = db.queryForObject("SELECT state FROM github_reviews WHERE installation_id=?",
                    String.class,installation);
            if (state.equals(current)) return;
            assertNotEquals("failed",current,checks.toString());
            Thread.sleep(120);
        }
        fail("Timed out waiting for " + state);
    }

    @Test void signatureLifecycleAndStaleCommit() throws Exception {
        String stale = event(33,"opened","e".repeat(40));
        var unsigned = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/github/webhook"))
                .header("Content-Type","application/json").header("X-GitHub-Event","pull_request")
                .POST(HttpRequest.BodyPublishers.ofString(stale)).build();
        assertEquals(401,HttpClient.newHttpClient().send(unsigned,HttpResponse.BodyHandlers.discarding()).statusCode());
        assertEquals(401,deliver("pull_request",stale,false));
        assertEquals(204,deliver("pull_request",event(33,"closed",HEAD),true));
        assertEquals(204,installation(33,"created"));
        assertEquals(204,installation(33,"suspend"));
        assertEquals(204,deliver("pull_request",stale,true));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM github_reviews WHERE installation_id=33",Integer.class));
        assertEquals(204,installation(33,"unsuspend"));
        assertEquals(202,deliver("pull_request",stale,true));
        waitFor(33,"cancelled");
        assertEquals(204,installation(33,"deleted"));
        assertEquals(204,deliver("pull_request",stale,true));
    }

    @Test void signedPrRunsOnceWithScopedPolicyCheckAndInlineReview() throws Exception {
        assertEquals(204,installation(11,"created"));
        db.update("INSERT INTO github_policies VALUES (11,55,'local',1)");
        assertEquals(202,deliver("pull_request",event(11,"opened",HEAD),true));
        assertEquals(204,deliver("pull_request",event(11,"synchronize",HEAD),true));
        waitFor(11,"completed");
        assertEquals(204,deliver("pull_request",event(11,"reopened",HEAD),true));
        assertEquals(1,created.get());
        assertEquals(1,comments.size());
        assertEquals(2,previous.size());
        assertEquals(2,previous.get(0).path("line").asInt());
        assertEquals(3,previous.get(1).path("line").asInt());
        assertEquals("RIGHT",previous.get(0).path("side").asString());
        assertEquals("failure",checks.get(0).path("conclusion").asString());
        assertEquals(2,checks.get(0).at("/output/annotations").size());
        assertTrue(checks.get(0).at("/output/annotations/0/title").asString().contains("CRITICAL"));
        assertTrue(checks.get(0).at("/output/summary").asString().contains("misc.py"));
        assertTrue(checks.get(0).at("/output/summary").asString().contains("view.tsx"));
        assertNotNull(modelBody);
        assertFalse((modelBody + comments + checks).contains("demo-4d2K9x"));
        UUID id = db.queryForObject("SELECT id FROM github_reviews WHERE installation_id=11",UUID.class);
        assertTrue(store.get(id,"github:11:55",false).contains("local"));
        assertEquals(404,assertThrows(ApiError.class,()->store.get(id,"github:12:55",false)).status);
        assertEquals(202,deliver("pull_request",event(12,"opened",HEAD),true));
        waitFor(12,"completed");
        assertEquals(2,created.get());
        assertEquals(1,comments.size());
        assertFalse(store.history("github:12:55").contains("local"));
        db.update("UPDATE review_jobs SET finished_at=now()-interval '2 hours' WHERE id=?",id);
        assertEquals(404,assertThrows(ApiError.class,()->store.get(id,"github:11:55",false)).status);
        store.purge();
        assertEquals(0,db.queryForObject("SELECT count(*) FROM review_jobs WHERE id=?",Integer.class,id));
        assertEquals(204,installation(12,"deleted"));
        assertEquals("[]",store.history("github:12:55"));
    }

    @Test void cloudNeedsSeparatePermissionPerInstallationAndRepository() {
        String owner = "github:101:55";
        var policy = new LlmSettings("", "", "model","test",List.of(LlmPrompt.hash(owner)),
                .7,false,3,4096,2,60,0,5000,500,1,1);
        assertDoesNotThrow(()->policy.authorize("cloud",owner));
        assertEquals(403,assertThrows(ApiError.class,()->policy.authorize("cloud","github:102:55")).status);
        assertEquals(403,assertThrows(ApiError.class,()->policy.authorize("cloud","github:101:56")).status);
    }

    @Test void yamlAndModelBoundaries() {
        assertEquals(0,GithubChanges.yaml("").size());
        assertThrows(RuntimeException.class,()->GithubChanges.yaml("llm: cloud"));
        assertThrows(RuntimeException.class,()->GithubChanges.yaml("failOn: high\nfailOn: low"));
        assertThrows(RuntimeException.class,()->GithubChanges.yaml("!!java.lang.Runtime {}"));
        assertFalse(GithubReport.literal("@user ![x](link) <tag>").contains("@"));
        assertTrue(GithubChanges.risk("auth.py","+execute(sql)")>GithubChanges.risk("misc.py","+x=1"));
    }
}
