package io.github.kkami121.review;

import io.github.kkami121.codeanalyzer.CodeAnalyzer;
import io.github.kkami121.codeanalyzer.json.Json;
import io.github.kkami121.codeanalyzer.json.JsonMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

@RestController
@RequestMapping(value = "/v1", produces = "application/json;charset=UTF-8")
class ReviewController {
    private final Settings settings;
    private final ReviewStore store;
    private final ReviewService service;
    private final ReviewMetrics metrics;
    private final java.util.concurrent.Semaphore submissions = new java.util.concurrent.Semaphore(4);

    ReviewController(Settings settings, ReviewStore store, ReviewService service, ReviewMetrics metrics) {
        this.settings = settings;
        this.store = store;
        this.service = service;
        this.metrics = metrics;
    }

    @ModelAttribute
    void disableCaching(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    private String keyHash(HttpServletRequest request) {
        String key = request.getHeader("X-API-Key");
        if (key == null || key.isBlank() || key.length() > 512) throw new ApiError(401, "UNAUTHORIZED");
        String hash;
        try {
            hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        return hash;
    }

    private String authenticate(HttpServletRequest request) {
        String hash = keyHash(request);
        if (!settings.keyHashes().contains(hash)) throw new ApiError(401, "UNAUTHORIZED");
        if (!store.consume(hash)) throw new ApiError(429, "RATE_LIMITED");
        return hash;
    }

    @GetMapping("/health")
    String health() {
        store.checkHealth();
        return "{\"status\":\"ok\"}";
    }

    @GetMapping("/metrics")
    String metrics(HttpServletRequest request) {
        if (settings.metricsKeyHash().isEmpty()) throw new ApiError(404, "METRICS_DISABLED");
        String hash = keyHash(request);
        if (!MessageDigest.isEqual(hash.getBytes(UTF_8),settings.metricsKeyHash().getBytes(UTF_8))) {
            throw new ApiError(401, "UNAUTHORIZED");
        }
        if (!store.consume(hash)) throw new ApiError(429, "RATE_LIMITED");
        return metrics.snapshot();
    }

    @GetMapping("/rules")
    String rules(HttpServletRequest request) {
        authenticate(request);
        return Json.write(CodeAnalyzer.rules().stream().map(JsonMapper::toMap).toList());
    }

    @GetMapping("/example")
    String example() {
        return Example.JSON;
    }

    // A single immutable example can be viewed before authentication. No user input or DB writes.
    private static final class Example {
        static final String JSON = create();

        private static String create() {
            var sample = Map.of("path", "user_service.py", "content", """
                    import sqlite3
                    import hashlib
                    import requests

                    def get_user(user_id):
                        conn = sqlite3.connect("users.db")
                        cursor = conn.cursor()
                        sql = f"SELECT * FROM users WHERE id = {user_id}"
                        cursor.execute(sql)
                        return cursor.fetchone()


                    def hash_password(password):
                        return hashlib.md5(password.encode()).hexdigest()


                    def fetch_profile(user_id):
                        api_key = "demo-4d2K9x"
                        url = f"https://example.com/api/users/{user_id}"
                        headers = {"Authorization": f"Bearer {api_key}"}
                        response = requests.get(url, headers=headers)
                        return response.json()
                    """.stripTrailing());
            var input = ReviewInput.parse(Json.write(Map.of("files",List.of(sample))).getBytes(UTF_8),1,4096);
            return Json.write(Map.of("file",sample,"result",ReviewEngine.analyze(input).get("result")));
        }
    }

    @GetMapping("/reviews")
    String history(HttpServletRequest request) {
        return store.history(authenticate(request));
    }

    @PostMapping(value = "/reviews", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<String> submit(HttpServletRequest request) throws IOException {
        String hash = authenticate(request);
        int limit = settings.maxBodyBytes();
        if (request.getContentLengthLong() > limit) throw new ApiError(413, "BODY_TOO_LARGE");
        if (!submissions.tryAcquire()) throw new ApiError(503, "SUBMISSION_BUSY");
        try {
            return readSubmission(request, hash, limit);
        } finally {
            submissions.release();
        }
    }

    private ResponseEntity<String> readSubmission(HttpServletRequest request, String hash, int limit) throws IOException {
        byte[] body = request.getInputStream().readNBytes(limit + 1);
        if (body.length > limit) throw new ApiError(413, "BODY_TOO_LARGE");
        UUID id = UUID.randomUUID();
        if (!service.submit(id, hash, body)) {
            return ResponseEntity.accepted().body(Json.write(Map.of("id", id.toString(), "status", "queued")));
        }
        return ResponseEntity.ok(store.get(id, hash, false));
    }

    @GetMapping("/reviews/{id}")
    String review(@PathVariable UUID id, HttpServletRequest request) {
        return store.get(id, authenticate(request), false);
    }

    @GetMapping(value = "/reviews/{id}/sarif", produces = {"application/sarif+json", "application/json"})
    ResponseEntity<byte[]> sarif(@PathVariable UUID id, HttpServletRequest request) {
        String json = store.get(id, authenticate(request), true);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/sarif+json")).body(json.getBytes(UTF_8));
    }

    @ExceptionHandler(ApiError.class)
    ResponseEntity<String> problem(ApiError error) {
        return ResponseEntity.status(error.status).contentType(MediaType.APPLICATION_JSON)
                .body(Json.write(Map.of("error", error.getMessage())));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<String> unexpected(Exception error) {
        return problem(error instanceof org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
                ? new ApiError(400, "INVALID_ID") : new ApiError(503, "SERVICE_UNAVAILABLE"));
    }
}
