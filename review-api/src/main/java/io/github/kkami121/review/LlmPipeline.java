package io.github.kkami121.review;

import io.github.kkami121.codeanalyzer.analysis.Severity;
import io.github.kkami121.codeanalyzer.json.Json;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

@Component
final class LlmPipeline {
    private record Cached(long until, List<LlmFinding> items) {}
    private final Map<String,Cached> cache = new LinkedHashMap<>();
    private final LlmSettings settings;
    private final LlmLedger ledger;
    private final LlmReviewer local;
    private final LlmReviewer cloud;

    @Autowired
    LlmPipeline(LlmSettings settings, LlmLedger ledger) {
        this(settings,ledger,new LlmReviewer.Local(settings),new LlmReviewer.Cloud(settings));
    }

    LlmPipeline(LlmSettings settings, LlmLedger ledger, LlmReviewer local, LlmReviewer cloud) {
        this.settings = settings;
        this.ledger = ledger;
        this.local = local;
        this.cloud = cloud;
    }

    LlmSettings settings() { return settings; }

    @Scheduled(fixedDelay = 60000)
    synchronized void expire() {
        cache.values().removeIf(c -> c.until() <= System.currentTimeMillis());
    }

    private synchronized void remember(String key, List<LlmFinding> items) {
        if (settings.cacheMinutes() == 0) return;
        if (cache.size() >= 256) cache.remove(cache.keySet().iterator().next());
        cache.put(key,new Cached(System.currentTimeMillis()+settings.cacheMinutes()*60000L,items));
    }

    private static final class Usage {
        long input, output, cost;
        int calls, hits, processed, skipped, rejected, merged, added;
        boolean masked, estimated;
        String reason;

        Map<String,Object> summary(String mode, String model) {
            Map<String,Object> info = new LinkedHashMap<>();
            info.put("mode",mode);
            info.put("model",model);
            info.put("promptVersion",LlmPrompt.VERSION);
            info.put("status",reason == null ? "completed" : processed > 0 ? "partial" : "skipped");
            info.put("reason",reason);
            info.put("masked",masked);
            info.put("calls",calls);
            info.put("cacheHits",hits);
            info.put("processedHunks",processed);
            info.put("skippedHunks",skipped);
            info.put("rejected",rejected);
            info.put("merged",merged);
            info.put("added",added);
            info.put("inputTokens",input);
            info.put("outputTokens",output);
            info.put("costMicrosUsd",cost);
            info.put("estimatedUsage",estimated);
            return info;
        }
    }

    @SuppressWarnings("unchecked")
    String enrich(String hash, ReviewInput input, String raw) {
        Map<String,Object> root = (Map<String,Object>) Json.parse(raw);
        var result = (Map<String,Object>) root.get("result");
        var rules = (List<Map<String,Object>>) result.get("findings");
        var summary = (Map<String,Object>) result.get("summary");
        var secrets = (Map<?,?>) root.remove("secretLines");
        boolean remote = input.llm().equals("cloud");
        String model = remote ? settings.cloudModel() : settings.localModel();
        Usage usage = new Usage();
        long deadline = System.nanoTime() + Duration.ofSeconds(settings.timeoutSeconds()).toNanos();
        List<Map<String,Object>> combined = new ArrayList<>(rules);
        Map<String,Integer> counts = new LinkedHashMap<>();
        for (var severity : Severity.values()) counts.put(severity.name(),0);
        try {
            settings.authorize(input.llm(),hash);
            ReviewHunks hunks = new ReviewHunks(input,secrets,rules,settings);
            usage.masked = hunks.masked;
            usage.skipped = hunks.skipped + hunks.chunks.size();
            if (hunks.chunks.isEmpty()) usage.reason = "NO_REVIEWABLE_CHANGES";
            else if (hunks.skipped > 0) usage.reason = "SKIPPED_INPUT";
            for (var hunk : hunks.chunks) {
                String body = LlmPrompt.body(model, remote, hunk.data());
                String key = LlmPrompt.hash(Json.write(Arrays.asList(hash,input.repository(),input.llm(),
                        model,LlmPrompt.VERSION,settings.confidence(),body)));
                List<LlmFinding> findings = call(hash,remote,body,key,hunk,deadline,usage);
                if (findings == null) {
                    if ("TOKEN_LIMIT".equals(usage.reason) || "INVALID_RESPONSE".equals(usage.reason)) continue;
                    break;
                }
                usage.skipped--;
                usage.processed++;
                for (LlmFinding f : findings) {
                    if (combined.stream().anyMatch(f::duplicates)) {
                        usage.merged++;
                        continue;
                    }
                    combined.add(f.asMap(key));
                    counts.merge(f.severity().name(),1,Integer::sum);
                    usage.added++;
                    if (settings.block() && f.severity().compareTo(input.threshold()) >= 0) summary.put("passed",false);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            usage.reason = "INTERRUPTED";
        } catch (IOException e) {
            usage.reason = e instanceof java.net.http.HttpTimeoutException ? "TIME_LIMIT" : "PROVIDER_UNAVAILABLE";
        } catch (RuntimeException e) {
            // Keep the rule result without exposing input, provider errors or credentials.
            usage.reason = "LLM_UNAVAILABLE";
        }
        result.put("findings",combined);
        result.put("llm",usage.summary(input.llm(),model));
        summary.put("llmSeverityCounts",counts);
        return Json.write(root);
    }

    private List<LlmFinding> call(String hash, boolean remote, String body, String key, ReviewHunks.Hunk hunk,
                                  long deadline, Usage usage) throws IOException, InterruptedException {
        synchronized (this) {
            Cached saved = cache.get(key);
            if (saved != null && saved.until() > System.currentTimeMillis()) {
                usage.hits++;
                return saved.items();
            }
        }
        // Reserve conservatively using UTF-8 bytes plus framing allowance, then settle provider usage.
        int maxInput = body.getBytes(StandardCharsets.UTF_8).length + 64;
        if (maxInput + LlmPrompt.OUTPUT_TOKENS > settings.maxTokens()) {
            usage.reason = "TOKEN_LIMIT";
            return null;
        }
        for (int attempt=0; attempt<2; attempt++) {
            if (usage.calls >= settings.maxCalls()) { usage.reason = "CALL_LIMIT"; return null; }
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) { usage.reason = "TIME_LIMIT"; return null; }
            var hold = ledger.reserve(hash, remote, maxInput, LlmPrompt.OUTPUT_TOKENS);
            if (hold == null) { usage.reason = "BUDGET_LIMIT"; return null; }
            usage.calls++;
            LlmReviewer.Reply reply = null;
            try {
                reply = (remote ? cloud : local).review(body, Duration.ofNanos(remaining));
            } finally {
                if (reply == null || reply.inputTokens() < 0 || reply.outputTokens() < 0) {
                    usage.estimated = true;
                    usage.input += maxInput;
                    usage.output += LlmPrompt.OUTPUT_TOKENS;
                    usage.cost += hold.micros();
                } else {
                    long cost = ledger.cost(remote,reply.inputTokens(),reply.outputTokens());
                    usage.input += reply.inputTokens();
                    usage.output += reply.outputTokens();
                    usage.cost += cost;
                    ledger.settle(hold,(long) reply.inputTokens()+reply.outputTokens(),cost);
                }
            }
            try {
                var all = LlmFinding.parse(reply.content());
                var valid = all.stream().filter(f -> f.within(hunk,settings.confidence())).toList();
                usage.rejected += all.size() - valid.size();
                remember(key,valid);
                return valid;
            } catch (IllegalArgumentException e) {
                if (attempt == 1) usage.reason = "INVALID_RESPONSE";
            }
        }
        return null;
    }
}
