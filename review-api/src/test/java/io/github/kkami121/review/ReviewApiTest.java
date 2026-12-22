package io.github.kkami121.review;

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
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ReviewApiTest {
    private static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:16-alpine");
    private static final String SIGNING = UUID.randomUUID().toString();
    private static final String KEY = UUID.randomUUID().toString();
    private static final String OTHER = UUID.randomUUID().toString();
    private static final String RATE = UUID.randomUUID().toString();
    private static final String MONITOR = UUID.randomUUID().toString();
    private static final Map<String, String> callbacks = new ConcurrentHashMap<>();
    private static final JsonMapper JSON = new JsonMapper();
    private static HttpServer callback;
    private static volatile String lastModelRequest;
    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort int port;
    @Autowired JdbcTemplate db;
    @Autowired ReviewStore store;
    @Autowired PayloadCipher cipher;
    @Autowired WorkerProcess worker;
    @Autowired Settings settings;
    @Autowired LlmPipeline llm;

    @Test void monthlyLimitsAreIsolatedAndSettled() {
        var config = new LlmSettings("", "", "demo", "", List.of(), 0.7, false,
                3,4096,2,60,0,5000,500,1000,2000);
        var ledger = new LlmLedger(db,config);
        String a = hash(UUID.randomUUID().toString());
        String b = hash(UUID.randomUUID().toString());
        var hold = ledger.reserve(a,true,200,100);
        assertNotNull(hold);
        assertEquals(400,hold.micros());
        assertNull(ledger.reserve(a,true,200,100));
        assertNotNull(ledger.reserve(b,true,200,100));
        ledger.settle(hold,50,60);
        assertNotNull(ledger.reserve(a,true,200,100));
        assertNotNull(ledger.reserve(a,false,4000,500));
        assertNull(ledger.reserve(a,false,200,100));
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(UTF_8)));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        DB.start();
        callback = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        callback.createContext("/v1/chat/completions", exchange -> {
            lastModelRequest = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
            var answer = Map.of("findings",List.of(Map.of("path","f.py","line",2,"endLine",2,
                    "category","bug","severity","high","confidence",0.9,"message","Division by zero")));
            var reply = Map.of("choices",List.of(Map.of("message",Map.of("content",Json.write(answer)))),
                    "usage",Map.of("prompt_tokens",300,"completion_tokens",45));
            byte[] bytes = Json.write(reply).getBytes(UTF_8);
            exchange.sendResponseHeaders(200,bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        callback.createContext("/", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            try {
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(SIGNING.getBytes(UTF_8), "HmacSHA256"));
                String expected = "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
                if (expected.equals(exchange.getRequestHeaders().getFirst("X-Review-Signature"))) {
                    JsonNode event = JSON.readTree(body);
                    if (event.size() == 3 && event.has("timestamp")) {
                        callbacks.put(event.get("id").asString(), event.get("status").asString());
                    }
                }
            } catch (Exception e) {
                throw new IOException(e);
            }
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        callback.start();
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
        registry.add("review.key-hashes", () -> String.join(",", hash(KEY), hash(OTHER), hash(RATE)));
        registry.add("review.queue-key", () -> hash(SIGNING));
        registry.add("review.metrics-key-hash", () -> hash(MONITOR));
        registry.add("review.webhook-url", () -> "http://127.0.0.1:" + callback.getAddress().getPort());
        registry.add("review.webhook-secret", () -> SIGNING);
        registry.add("review.llm.local-url", () -> "http://127.0.0.1:" + callback.getAddress().getPort() + "/v1/chat/completions");
        registry.add("review.llm.cloud-keys", () -> "");
        registry.add("review.max-files", () -> 4);
        registry.add("review.max-body-bytes", () -> 4096);
        registry.add("review.max-file-bytes", () -> 1024);
        registry.add("review.sync-files", () -> 2);
        registry.add("review.requests-per-minute", () -> 60);
    }

    @AfterAll static void stop(@Autowired org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler scheduler)
            throws InterruptedException {
        var executor = scheduler.getScheduledThreadPoolExecutor();
        scheduler.shutdown();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        if (callback != null) callback.stop(0);
        DB.stop();
    }

    private JsonNode request(String path, String key, String body, int status) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/" + path))
                .timeout(Duration.ofSeconds(30));
        if (key != null) builder.header("X-API-Key", key);
        if (body != null) builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), response::body);
        assertEquals("no-store", response.headers().firstValue("cache-control").orElse(""));
        if (status < 300 && !path.endsWith("/sarif")) {
            assertTrue(response.headers().firstValue("content-type").orElse("")
                    .toLowerCase(Locale.ROOT).contains("charset=utf-8"));
        }
        return JSON.readTree(response.body());
    }

    @Test void reviewPageAndModulesAreServedFromTheApi() throws Exception {
        for (String asset : List.of("", "app.js", "ui.js", "editor.js", "results.js", "app.css")) {
            URI uri = URI.create("http://127.0.0.1:" + port + "/" + asset);
            var response = client.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode(), asset);
            assertFalse(response.body().contains(KEY));
            if (asset.isEmpty()) assertTrue(response.body().contains("src=\"app.js\""));
            if (asset.endsWith(".js")) assertTrue(response.headers().firstValue("content-type")
                    .orElse("").contains("javascript"));
        }
    }

    @Test void historyLimitsRetainedJobsInNewestFirstOrder() throws Exception {
        String owner = hash(UUID.randomUUID().toString());
        db.update("""
                INSERT INTO review_jobs(id, key_hash, repository, status, created_at, finished_at)
                SELECT gen_random_uuid(), ?, 'test/job' || n, 'failed',
                       now() - n * interval '1 minute', now()
                FROM generate_series(1,51) AS n
                """, owner);
        var history = JSON.readTree(store.history(owner));
        assertEquals(50, history.size());
        assertEquals("test/job1", history.at("/0/repository").asString());
        assertEquals("test/job50", history.at("/49/repository").asString());
    }

    @Test void webExampleHasRealFindingsWithoutSavingASource() throws Exception {
        int before = db.queryForObject("SELECT count(*) FROM review_jobs",Integer.class);
        var example = request("example",null,null,200);
        assertEquals("user_service.py", example.at("/file/path").asString());
        assertEquals("sql-injection", example.at("/result/findings/0/ruleId").asString());
        assertEquals(before, db.queryForObject("SELECT count(*) FROM review_jobs",Integer.class));
        request("reviews",null,null,401);
    }

    @Test void changesScopeOwnershipAndSarif() throws Exception {
        var a = Map.of("path","src/a.py", "content","password='zZ9!xQ'\neval(x)\n",
                "patch","--- a/src/a.py\n+++ b/src/a.py\n@@ -2 +2 @@\n-print(x)\n+eval(x)\n");
        var b = Map.of("path","B.java", "content","class B { String password = \"zZ9!xQ\"; }\n",
                "patch","@@ -0,0 +1 @@\n+class B { String password = \"zZ9!xQ\"; }\n");
        var result = request("reviews", KEY, Json.write(Map.of("files",List.of(a,b),
                "options",Map.of("scope","changed","config", Map.of("rules",Map.of("code-injection","critical"))))), 200);
        assertEquals(2, result.get("findings").size());
        assertEquals(2, result.at("/findings/0/line").asInt());
        assertEquals("rule", result.at("/findings/0/source").asString());
        assertEquals("CRITICAL",result.at("/findings/0/severity").asString());
        assertFalse(result.at("/summary/passed").asBoolean());
        assertFalse(result.toString().contains("zZ9!xQ"));
        String id = result.get("id").asString();
        assertEquals(result, request("reviews/"+id, KEY, null, 200));
        JsonNode history = request("reviews", KEY, null, 200);
        assertEquals(id,history.at("/0/id").asString());
        assertEquals("src/a.py",history.at("/0/path").asString());
        assertEquals(2,history.at("/0/fileCount").asInt());
        assertFalse(history.toString().contains("zZ9!xQ"));
        assertFalse(request("reviews", OTHER, null, 200).toString().contains(id));
        var sarif = request("reviews/"+id+"/sarif", KEY, null, 200);
        assertEquals(2, sarif.at("/runs/0/results").size());
        assertFalse(sarif.toString().contains("zZ9!xQ"));
        request("reviews/"+id, OTHER, null, 404);
        request("reviews/"+id+"/sarif", OTHER, null, 404);
        assertTrue(db.queryForObject("SELECT payload IS NULL FROM review_jobs WHERE id=?::uuid", Boolean.class,id));
    }

    @Test void asyncUnsupportedAndWebhook() throws Exception {
        var result = request("reviews",KEY,Json.write(Map.of("files",List.of(
                Map.of("path","a.tsx","content","const x=1;","patch","not a text patch"),
                Map.of("path","b.bin","content","abc"),
                Map.of("path","c.py","content","eval(x)")), "options",Map.of("scope","changed"))),202);
        String id = result.get("id").asString();
        assertEquals("queued",result.get("status").asString());
        for (int i=0; i<100 && !callbacks.containsKey(id); i++) Thread.sleep(150);
        assertEquals("completed", callbacks.get(id));
        var stored = request("reviews/"+id, KEY,null,200);
        assertFalse(stored.at("/files/0/rulesApplied").asBoolean());
        assertEquals("unsupported",stored.at("/files/1/reason").asString());
        assertEquals("missing_patch",stored.at("/files/2/reason").asString());
        assertFalse(stored.at("/summary/complete").asBoolean());
        assertFalse(stored.at("/summary/passed").asBoolean());
        assertTrue(db.queryForObject("SELECT payload IS NULL FROM review_jobs WHERE id=?::uuid", Boolean.class,id));
    }

    @Test void localReviewSeparatesFindingsAndKeepsSarifRuleOnly() throws Exception {
        String body = Json.write(Map.of("files", List.of(Map.of("path","f.py",
                "content","password = 'zZ9!xQ'\nx = 1 / n\n", "patch","@@ -2 +2 @@\n-x = 1\n+x = 1 / n\n")),
                "options",Map.of("scope","changed","llm","local")));
        String id = request("reviews",KEY,body,202).get("id").asString();
        for (int i=0; i<100 && !callbacks.containsKey(id); i++) Thread.sleep(150);
        assertEquals("completed",callbacks.get(id));
        var result = request("reviews/"+id,KEY,null,200);
        assertEquals("completed",result.at("/llm/status").asString());
        assertEquals("llm",result.at("/findings/0/source").asString());
        assertTrue(result.at("/summary/passed").asBoolean());
        assertTrue(result.at("/llm/masked").asBoolean());
        assertTrue(lastModelRequest.contains("[REDACTED]"));
        assertFalse(lastModelRequest.contains("zZ9!xQ"));
        assertFalse(lastModelRequest.contains(KEY));
        assertEquals(0,request("reviews/"+id+"/sarif",KEY,null,200).at("/runs/0/results").size());
        assertTrue(db.queryForObject("SELECT payload IS NULL FROM review_jobs WHERE id=?::uuid",Boolean.class,id));
    }

    @Test void authenticationUsageAndLimits() throws Exception {
        request("health",null,null,200);
        request("rules",null,null,401);
        request("reviews","wrong","{}",401);
        assertEquals(29,request("rules",RATE,null,200).size());
        assertEquals(1, db.queryForObject("SELECT sum(requests) FROM review_usage WHERE key_hash=?", Integer.class,hash(RATE)));
        db.update("""
                INSERT INTO review_usage(key_hash,bucket,requests)
                SELECT ?,date_trunc('minute',now())+i*interval '1 minute',60 FROM generate_series(0,1) i
                ON CONFLICT(key_hash,bucket) DO UPDATE SET requests=60
                """,hash(RATE));
        request("rules",RATE,null,429);
        request("rules",OTHER,null,200);
        request("reviews",KEY,"x".repeat(4097),413);
        request("reviews",KEY,Json.write(Map.of("files",List.of(Map.of("path","x.py","content","한".repeat(400))))),413);
        request("reviews",KEY,"{\"files\":[1,2,3,4,5]}",413);
        request("reviews",KEY,"{\"files\":[{\"path\":\"../x.py\",\"content\":\"\"}]}",400);
        request("reviews",KEY,"{\"files\":[{\"path\":\"a.py\",\"content\":\"x\"}],\"options\":{\"llm\":\"cloud\"}}",403);
        request("reviews",KEY,Json.write(Map.of("options", Map.of("scope","changed"),
                "files",List.of(Map.of("path","a.py","content","x","patch","@@ -0,0 +1,2 @@\n+x\n")))),400);
    }

    @Test void monitoringIsIsolatedAndOnlyReportsAggregates() throws Exception {
        request("metrics",null,null,401);
        request("metrics",KEY,null,401);
        request("reviews",MONITOR,null,401);
        var before = request("metrics",MONITOR,null,200);
        request("rules",null,null,401);
        request("rules",KEY,null,200);
        var after = request("metrics",MONITOR,null,200);
        assertEquals(before.at("/httpSinceStart/requests").asLong()+2,after.at("/httpSinceStart/requests").asLong());
        assertEquals(before.at("/httpSinceStart/clientErrors").asLong()+1,after.at("/httpSinceStart/clientErrors").asLong());
        assertTrue(after.at("/httpSinceStart/meanMs").asDouble()>0);
        assertTrue(after.at("/reviewsLastHour/failureRate").isNumber());
        assertFalse(after.toString().contains(hash(KEY)));
        assertFalse(after.toString().contains(MONITOR));
        var ledger = new LlmLedger(db,new LlmSettings("","","demo","",List.of(),0.7,false,
                3,4096,2,60,0,5000,500,1000,2000));
        var hold = ledger.reserve(hash(UUID.randomUUID().toString()),true,200,100);
        ledger.settle(hold,50,60);
        var usage = request("metrics",MONITOR,null,200);
        assertEquals(after.at("/llmMonth/tokens").asLong()+50,usage.at("/llmMonth/tokens").asLong());
        assertEquals(after.at("/llmMonth/costMicrosUsd").asLong()+60,usage.at("/llmMonth/costMicrosUsd").asLong());
    }

    @Test void nestedSourceIsRejectedInsideWorkerAndDoesNotBlockNextJob() throws Exception {
        String deep = "(".repeat(129) + "1" + ")".repeat(129);
        for (var path : List.of("x.py","X.java")) {
            String body = Json.write(Map.of("files",List.of(Map.of("path",path,"content",deep))));
            assertEquals("SOURCE_TOO_DEEP",request("reviews",KEY,body,413).get("error").asString());
        }
        var safe = Map.of("path","x.py","content","text = '" + deep + "' # " + deep);
        assertEquals("completed",request("reviews",KEY,Json.write(Map.of("files",List.of(safe))),200)
                .get("status").asString());
        request("reviews",KEY,"[".repeat(100)+"0"+"]".repeat(100),400);
        request("health",null,null,200);
    }

    @Test void hugeAndWideInputIsBoundedBeforeAnalysis() {
        String code = "a".repeat(1048577);
        byte[] body = Json.write(Map.of("files",List.of(Map.of("path","x.py","content",code)))).getBytes(UTF_8);
        assertEquals("FILE_TOO_LARGE",assertThrows(ApiError.class,()->ReviewInput.parse(body,1,1048576)).getMessage());
        byte[] wide = ("["+"0,".repeat(20000)+"0]").getBytes(UTF_8);
        assertEquals("REQUEST_TOO_COMPLEX",assertThrows(ApiError.class,()->ReviewInput.parse(wide,1,1048576)).getMessage());
        String nested = "if a:\n";
        StringBuilder codeBlock = new StringBuilder();
        for (int i=0;i<130;i++) codeBlock.append(" ".repeat(i)).append(nested);
        assertTrue(ReviewEngine.tooDeep(new io.github.kkami121.codeanalyzer.SourceFile("x.py",codeBlock.toString())));
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void deleteOnClaimHandsOffOnceAndStillAllowsLlm() {
        var strict = new Settings(settings.keyHashes(),settings.queueKey(),"","",5,
                2,1024,4096,0,0,1000,1,60,1,true,"");
        var queue = new ReviewStore(db,strict);
        UUID id = UUID.randomUUID();
        byte[] body = "{\"files\":[{\"path\":\"x.py\",\"content\":\"x\"}]}".getBytes(UTF_8);
        queue.insert(id,hash(KEY),ReviewInput.parse(body,1,1024),cipher.encrypt(id,body));
        var job = queue.claim();
        assertEquals(id,job.id());
        assertArrayEquals(body,cipher.decrypt(id,job.payload()));
        assertTrue(db.queryForObject("SELECT payload IS NULL AND payload_expires IS NULL FROM review_jobs WHERE id=?",
                Boolean.class,id));
        assertTrue(queue.beginLlm(job,60));
        assertFalse(queue.retry(job));
        db.update("UPDATE review_jobs SET lease_until=now()-interval '1 second' WHERE id=?",id);
        queue.recover();
        assertEquals("WORKER_LOST",db.queryForObject("SELECT error_code FROM review_jobs WHERE id=?",String.class,id));
    }

    @Test void timeoutTerminatesWorkerAndClearsInput() {
        var shortLimits = new Settings(settings.keyHashes(), settings.queueKey(), "", "", 5,
                2,1024,4096,2,1024,1,1,60,1,false,"");
        var service = new ReviewService(shortLimits,store,cipher,worker,llm);
        UUID id = UUID.randomUUID();
        try {
            var error = assertThrows(ApiError.class, () -> service.submit(id, hash(KEY),
                    "{\"files\":[{\"path\":\"a.py\",\"content\":\"x\"}]}".getBytes(UTF_8)));
            assertEquals(504,error.status);
            assertEquals("timed_out",JSON.readTree(store.get(id,hash(KEY),false)).get("status").asString());
            assertEquals(409,assertThrows(ApiError.class, () -> store.get(id,hash(KEY),true)).status);
        } finally {
            service.close();
        }
    }

    @Test void encryptedQueueExpiryAndRecovery() {
        UUID id = UUID.randomUUID();
        byte[] body = "{\"files\":[{\"path\":\"file.py\",\"content\":\"test input\"}]}".getBytes(UTF_8);
        byte[] encrypted = cipher.encrypt(id,body);
        assertFalse(new String(encrypted, UTF_8).contains("test input"));
        assertArrayEquals(body,cipher.decrypt(id,encrypted));
        assertThrows(ApiError.class, () -> cipher.decrypt(UUID.randomUUID(),encrypted));
        db.update("""
                INSERT INTO review_jobs(id,key_hash,status,payload,payload_expires)
                VALUES (?,?,'queued',?,now()-interval '1 second')
                """, id,hash(KEY),encrypted);
        store.recover();
        assertTrue(db.queryForObject("SELECT payload IS NULL AND error_code='PAYLOAD_EXPIRED' FROM review_jobs WHERE id=?",Boolean.class,id));
    }

    @Test void staleLeasesRetryOnlyWhileInputIsAvailable() throws Exception {
        UUID id = UUID.randomUUID();
        byte[] data = "{\"files\":[{\"path\":\"f.py\",\"content\":\"print(1)\"}]}".getBytes(UTF_8);
        db.update("""
                INSERT INTO review_jobs(id,key_hash,status,attempts,payload,payload_expires,lease_until)
                VALUES (?,?,'running',1,?,now()+interval '1 minute',now()-interval '1 second')
                """, id,hash(KEY),cipher.encrypt(id,data));
        store.recover();
        for (int i=0; i<100 && !callbacks.containsKey(id.toString()); i++) Thread.sleep(150);
        assertEquals("completed", callbacks.get(id.toString()));
        assertEquals(2, db.queryForObject("SELECT attempts FROM review_jobs WHERE id=?",Integer.class,id));
        store.finish(new ReviewStore.Job(id,1,null,hash(KEY)), null,"WORKER_LOST");
        assertEquals("completed",JSON.readTree(store.get(id,hash(KEY),false)).get("status").asString());
        db.update("UPDATE review_jobs SET finished_at=now()-interval '8 days' WHERE id=?",id);
        assertFalse(store.history(hash(KEY)).contains(id.toString()));
        assertEquals(404,assertThrows(ApiError.class, () -> store.get(id, hash(KEY),false)).status);
        store.purge();
        assertEquals(0, db.queryForObject("SELECT count(*) FROM review_jobs WHERE id=?",Integer.class,id));
    }
}
