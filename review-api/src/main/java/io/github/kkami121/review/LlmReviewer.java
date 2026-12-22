package io.github.kkami121.review;

import io.github.kkami121.codeanalyzer.json.Json;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

import static java.nio.charset.StandardCharsets.UTF_8;

interface LlmReviewer {
    record Reply(String content, int inputTokens, int outputTokens) {}
    Reply review(String body, Duration timeout) throws IOException, InterruptedException;

    final class Local implements LlmReviewer {
        private final LlmSettings settings;
        Local(LlmSettings settings) { this.settings = settings; }

        public Reply review(String body, Duration timeout) throws IOException, InterruptedException {
            return send(HttpRequest.newBuilder(URI.create(settings.localUrl())), body, timeout);
        }
    }

    final class Cloud implements LlmReviewer {
        private final LlmSettings settings;
        Cloud(LlmSettings settings) { this.settings = settings; }

        public Reply review(String body, Duration timeout) throws IOException, InterruptedException {
            var builder = HttpRequest.newBuilder(URI.create("https://api.openai.com/v1/chat/completions"))
                    .header("Authorization", "Bearer " + settings.cloudToken());
            return send(builder, body, timeout);
        }
    }

    HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    private static Reply send(HttpRequest.Builder builder, String body, Duration timeout)
            throws IOException, InterruptedException {
        var request = builder.timeout(timeout).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, UTF_8)).build();
        long end = System.nanoTime() + timeout.toNanos();
        var response = CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var stream = response.body()) {
            if (response.statusCode() != 200) throw new IOException("Provider unavailable");
            var read = CompletableFuture.supplyAsync(() -> {
                try { return stream.readNBytes(65537); }
                catch (IOException e) { throw new CompletionException(e); }
            });
            byte[] bytes = read.get(Math.max(1, end - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (bytes.length > 65536) throw new IOException("Response too large");
            var root = (Map<?, ?>) Json.parse(new String(bytes, UTF_8));
            var choice = (Map<?, ?>) ((List<?>) root.get("choices")).get(0);
            var message = (Map<?, ?>) choice.get("message");
            if (message.get("tool_calls") != null || message.get("refusal") != null) {
                throw new IOException("Unexpected model response");
            }
            var usage = (Map<?, ?>) root.get("usage");
            return new Reply((String) message.get("content"), tokens(usage, "prompt_tokens"),
                    tokens(usage, "completion_tokens"));
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            throw new IOException("Invalid provider response");
        }
    }

    private static int tokens(Map<?, ?> usage, String name) {
        return usage != null && usage.get(name) instanceof Long value && value >= 0
                ? Math.toIntExact(value) : -1;
    }
}
