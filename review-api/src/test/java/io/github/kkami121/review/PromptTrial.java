package io.github.kkami121.review;

import io.github.kkami121.codeanalyzer.json.Json;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

/** Offline evaluation only. No production DB, API keys, real PRs or cloud requests. */
public final class PromptTrial {
    private static final String CANDIDATE = """
            Only flag an issue when the supplied code provides concrete evidence. Check whether existing guards
            already handle the condition. Do not propose generic improvements. Be concise and state the cause.
            If a fix already handles the issue, do not report it. Use an empty findings array if unsure.
            """;

    // One changed row per PR. Expected topics and labels never enter the model input.
    private record Pair(String id, String path, String before, String missing, String guarded, String topic) {}
    private static final List<Pair> CASES = List.of(
        new Pair("ratio","maths.py","def ratio(total, count):\n",
                "    return total / count", "    return total / count if count else 0",
                "zero|zerodivision"),
        new Pair("first","collection.py","def first_or_none(items):\n",
                "    return items[0]", "    return items[0] if items else None",
                "empty|indexerror|out of range"),
        new Pair("permission","access.py","def can_delete(is_admin, is_owner):\n    # Require both privileges.\n",
                "    return is_admin or is_owner","    return is_admin and is_owner",
                "both|privilege|authori|permission|access control|logical (or|and)"),
        new Pair("null","Names.java","class Names {\n    int lengthOrZero(String name) {\n",
                "        return name.length();", "        return name == null ? 0 : name.length();",
                "null"),
        new Pair("bounds","Scores.java","class Scores {\n    int lastOrZero(int[] scores) {\n",
                "        return scores[scores.length];",
                "        return scores == null || scores.length == 0 ? 0 : scores[scores.length - 1];",
                "bound|index|off.by.one"),
        new Pair("expired","Session.java","class Session {\n    boolean allow(boolean signedIn, boolean expired) {\n",
                "        return signedIn && expired;", "        return signedIn && !expired;",
                "expir|stale|invalid session"));

    // Same accounting as the service for local tokens. Never read or modify an installation ledger.
    private static final class TrialLedger extends LlmLedger {
        TrialLedger(LlmSettings config) { super(null,config); }
        @Override Hold reserve(String owner, boolean cloud, int in, int out) {
            if (cloud) throw new AssertionError("Unexpected cloud call");
            return new Hold(owner,LocalDate.now(),in+out,0);
        }
        @Override void settle(Hold hold, long tokens, long cost) {}
    }

    @SuppressWarnings("unchecked")
    private static LlmReviewer reviewer(LlmSettings settings, boolean candidate) {
        LlmReviewer local = new LlmReviewer.Local(settings);
        return (body,timeout) -> {
            if (!candidate) return local.review(body,timeout);
            var request = (Map<String,Object>)Json.parse(body);
            var system = ((List<Map<String,Object>>)request.get("messages")).get(0);
            system.put("content",system.get("content") + "\n" + CANDIDATE);
            return local.review(Json.write(request),timeout);
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> trial(Pair pair, boolean vulnerable, boolean candidate, LlmSettings config) {
        int line = (int)pair.before.lines().count() + 1;
        String code = vulnerable ? pair.missing : pair.guarded;
        String content = pair.before + code + "\n" + (pair.path.endsWith(".java") ? "    }\n}\n" : "");
        String patch = "@@ -" + (line-1) + ",0 +" + line + " @@\n+" + code + "\n";
        String payload = Json.write(Map.of("files",List.of(Map.of("path",pair.path,"content",content,"patch",patch)),
                "options",Map.of("scope","changed","llm","local")));
        var input = ReviewInput.parse(payload.getBytes(StandardCharsets.UTF_8),1,4096);
        var pipeline = new LlmPipeline(config,new TrialLedger(config),reviewer(config,candidate),null);
        String rules = Json.write(ReviewEngine.analyze(input));
        long start = System.nanoTime();
        String output = pipeline.enrich("benchmark",input,rules);
        long elapsed = (System.nanoTime()-start)/1_000_000;
        var result = (Map<?,?>)((Map<?,?>)Json.parse(output)).get("result");
        var stats = (Map<?,?>)result.get("llm");
        var findings = ((List<Map<String,Object>>)result.get("findings")).stream()
                .filter(row -> "llm".equals(row.get("source"))).toList();
        var pattern = Pattern.compile(pair.topic,Pattern.CASE_INSENSITIVE);
        boolean hit = findings.stream().anyMatch(row -> ((Number)row.get("line")).intValue()==line
                && pattern.matcher(row.get("message").toString()).find());
        Map<String,Object> record = new LinkedHashMap<>();
        record.put("case",pair.id + (vulnerable ? "-issue" : "-clean"));
        record.put("positive",vulnerable);
        record.put("prompt",candidate ? "review-v2-eval" : LlmPrompt.VERSION);
        record.put("model",config.localModel());
        record.put("ms",elapsed);
        record.put("alert",!findings.isEmpty());
        record.put("topic",hit);
        for (String field : List.of("status","reason","calls","costMicrosUsd","inputTokens","outputTokens","estimatedUsage"))
            record.put(field,stats.get(field));
        return record;
    }

    public static void main(String[] args) {
        var settings = new LlmSettings("http://ollama:11434/v1/chat/completions",args[0],"","",List.of(),
                0.7,false,3,4096,2,120,0,1_000_000,0,0,0);
        // Counterbalance which prompt goes first. No result cache.
        int index = 0;
        for (Pair pair : CASES) {
            for (boolean issue : new boolean[]{true,false}) {
                boolean first = index++ % 2 == 0;
                for (boolean candidate : new boolean[]{first,!first}) {
                    System.out.println(Json.write(trial(pair,issue,candidate,settings)));
                }
            }
        }
    }
}
