package io.github.kkami121.review;

import io.github.kkami121.codeanalyzer.json.Json;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;

@Component
class Webhook {
    private final ReviewStore store;
    private final Settings settings;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    Webhook(ReviewStore store, Settings settings) {
        this.store = store;
        this.settings = settings;
    }

    @Scheduled(fixedDelay = 500)
    void deliver() {
        var event = store.nextNotification();
        if (event == null) return;
        byte[] body = Json.write(Map.of("id", event.id().toString(), "status", event.status(),
                "timestamp", Instant.now().getEpochSecond())).getBytes(UTF_8);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(settings.webhookSecret().getBytes(UTF_8), "HmacSHA256"));
            String signature = HexFormat.of().formatHex(mac.doFinal(body));
            var request = HttpRequest.newBuilder(URI.create(settings.webhookUrl()))
                    .timeout(Duration.ofSeconds(4)).header("Content-Type", "application/json")
                    .header("X-Review-Signature", "sha256=" + signature)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status >= 200 && status < 300) store.delivered(event);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | GeneralSecurityException ignored) {
            // The database already scheduled a bounded retry. Do not log URLs or message bodies.
        }
    }
}
