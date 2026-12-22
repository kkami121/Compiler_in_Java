package io.github.kkami121.review;

import io.github.kkami121.codeanalyzer.json.Json;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

import static java.nio.charset.StandardCharsets.UTF_8;

@Component
@ConditionalOnProperty(name="review.github.enabled", havingValue="true")
class GithubClient {
    static final JsonMapper JSON = new JsonMapper();
    private final String endpoint;
    private final String appId;
    private final PrivateKey key;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    GithubClient(@Value("${review.github.app-id}") String appId,
                 @Value("${review.github.private-key-file}") String file,
                 @Value("${review.github.api-url:https://api.github.com}") String endpoint)
            throws GeneralSecurityException, IOException {
        if (!endpoint.equals("https://api.github.com") && !endpoint.matches("http://127\\.0\\.0\\.1:[0-9]+"))
            throw new IllegalArgumentException("Unsupported GitHub API host");
        if (!appId.matches("[1-9][0-9]*")) throw new IllegalArgumentException("Invalid GitHub App ID");
        this.appId = appId;
        this.endpoint = endpoint;
        String pem = Files.readString(Path.of(file)).trim();
        if (!pem.startsWith("-----BEGIN PRIVATE KEY-----"))
            throw new IllegalArgumentException("GitHub App requires a PKCS#8 PEM");
        byte[] der = Base64.getMimeDecoder().decode(pem.replace("-----BEGIN PRIVATE KEY-----","")
                .replace("-----END PRIVATE KEY-----",""));
        key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
    }

    private static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String jwt() throws GeneralSecurityException {
        long now = Instant.now().getEpochSecond();
        String claims = Json.write(Map.of("iat",now-60,"exp",now+480,"iss",appId));
        String unsigned = b64("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(UTF_8)) + "." + b64(claims.getBytes(UTF_8));
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(key);
        signer.update(unsigned.getBytes(UTF_8));
        return unsigned + "." + b64(signer.sign());
    }

    static final class Failure extends IOException {
        final int status;
        Failure(int status) { super("GitHub HTTP " + status); this.status = status; }
    }

    private JsonNode send(String method, String path, String token, Object body) throws IOException, InterruptedException {
        var publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(Json.write(body), UTF_8);
        var request = HttpRequest.newBuilder(URI.create(endpoint + path)).timeout(Duration.ofSeconds(15))
                .header("Authorization","Bearer " + token).header("Accept","application/vnd.github+json")
                .header("Content-Type","application/json").header("User-Agent","Code-Analyzer-App")
                .method(method,publisher).build();
        var response = http.send(request,HttpResponse.BodyHandlers.ofInputStream());
        try (var stream = response.body()) {
            if (response.statusCode()/100 != 2) throw new Failure(response.statusCode());
            int max = 12 * 1024 * 1024;
            var future = CompletableFuture.supplyAsync(() -> {
                try { return stream.readNBytes(max+1); }
                catch (IOException e) { throw new CompletionException(e); }
            });
            try {
                byte[] data = future.get(15,TimeUnit.SECONDS);
                if (data.length > max) throw new Failure(413);
                return JSON.readTree(data);
            } catch (ExecutionException | TimeoutException error) {
                throw new IOException("GitHub response incomplete");
            }
        }
    }

    Session open(GithubJobs.Job job) throws GeneralSecurityException, IOException, InterruptedException {
        String token = send("POST","/app/installations/" + job.installation() + "/access_tokens",jwt(),
                Map.of("repository_ids",List.of(job.repositoryId()), "permissions",
                        Map.of("contents","read","pull_requests","write","checks","write")))
                .path("token").asString("");
        if (token.isBlank()) throw new IOException("Missing installation token");
        return new Session(job,token);
    }

    final class Session {
        private final GithubJobs.Job job;
        private final String token;
        private final String prefix;

        Session(GithubJobs.Job job, String token) {
            this.job = job;
            this.token = token;
            this.prefix = "/repos/" + job.repository();
        }

        JsonNode get(String path) throws IOException, InterruptedException {
            return send("GET",prefix + path,token,null);
        }

        JsonNode write(String method, String path, Object data) throws IOException, InterruptedException {
            return send(method,prefix + path,token,data);
        }

        long startCheck() throws IOException, InterruptedException {
            // Match the external id after a lost create response before attempting another POST.
            if (job.attempt()>1) {
                var existing = get("/commits/" + job.head() +
                        "/check-runs?filter=all&check_name=Code%20Analyzer%20App&per_page=100");
                for (var check : existing.path("check_runs")) {
                    if (job.id().toString().equals(check.path("external_id").asString("")))
                        return check.path("id").asLong();
                }
            }
            return write("POST","/check-runs",Map.of("name","Code Analyzer App","head_sha",job.head(),
                    "external_id",job.id().toString(),"status","in_progress")).path("id").asLong(0);
        }

        boolean current(JsonNode pr) {
            return "open".equals(pr.path("state").asString(""))
                    && job.base().equals(pr.at("/base/sha").asString(""))
                    && job.head().equals(pr.at("/head/sha").asString(""))
                    && job.repositoryId() == pr.at("/base/repo/id").asLong(0);
        }

        String marker() { return "<!-- code-analyzer-app:" + appId + ":"; }
    }
}
