package io.github.kkami121.review;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;

@RestController
@ConditionalOnProperty(name="review.github.enabled", havingValue="true")
class GithubWebhook {
    private static final JsonMapper JSON = new JsonMapper();
    private final SecretKeySpec secret;
    private final GithubJobs jobs;

    GithubWebhook(@Value("${review.github.webhook-secret}") String key, GithubJobs jobs) {
        if (key.length() < 32) throw new IllegalArgumentException("Configure a GitHub webhook secret");
        this.secret = new SecretKeySpec(key.getBytes(UTF_8), "HmacSHA256");
        this.jobs = jobs;
    }

    private boolean valid(String signature, byte[] payload) throws GeneralSecurityException {
        if (signature == null || !signature.matches("sha256=[a-fA-F0-9]{64}")) return false;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(secret);
        return MessageDigest.isEqual(mac.doFinal(payload), HexFormat.of().parseHex(signature.substring(7)));
    }

    @PostMapping(value="/github/webhook", consumes="application/json")
    ResponseEntity<Void> receive(HttpServletRequest request) throws IOException, GeneralSecurityException {
        int max = 2 * 1024 * 1024;
        byte[] raw = request.getInputStream().readNBytes(max + 1);
        if (raw.length > max) return ResponseEntity.status(413).build();
        if (!valid(request.getHeader("X-Hub-Signature-256"),raw)) return ResponseEntity.status(401).build();
        String event = request.getHeader("X-GitHub-Event");
        if ("ping".equals(event)) return ResponseEntity.noContent().build();
        if (!"pull_request".equals(event) && !"installation".equals(event)) return ResponseEntity.noContent().build();
        JsonNode payload;
        try {
            payload = JSON.readTree(raw);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().build();
        }
        if (payload == null || !payload.isObject()) return ResponseEntity.badRequest().build();
        long installation = payload.at("/installation/id").asLong(0);
        if (installation <= 0) return ResponseEntity.badRequest().build();
        String action = payload.path("action").asString("");
        if ("installation".equals(event)) {
            if (!payload.has("installation") || payload.has("repository")) return ResponseEntity.badRequest().build();
            jobs.installation(installation, action);
            return ResponseEntity.noContent().build();
        }
        if (!Set.of("opened","synchronize","reopened").contains(action)) return ResponseEntity.noContent().build();
        String repo = payload.at("/repository/full_name").asString("");
        long repoId = payload.at("/repository/id").asLong(0);
        JsonNode pr = payload.path("pull_request");
        int number = pr.path("number").asInt(0);
        String base = pr.at("/base/sha").asString("");
        String head = pr.at("/head/sha").asString("");
        if (repoId <= 0 || pr.at("/base/repo/id").asLong(0) != repoId || number <= 0
                || !repo.matches("[a-zA-Z0-9_-]{1,100}/[a-zA-Z0-9_.-]{1,100}")
                || !head.matches("[0-9a-f]{40}") || !base.matches("[0-9a-f]{40}")) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.status(jobs.accept(installation,repoId,repo,number,base,head) ? 202 : 204).build();
    }
}
