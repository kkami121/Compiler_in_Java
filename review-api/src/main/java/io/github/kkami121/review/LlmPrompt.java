package io.github.kkami121.review;

import io.github.kkami121.codeanalyzer.json.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

final class LlmPrompt {
    static final String VERSION = "review-v1";
    static final int OUTPUT_TOKENS = 512;
    private static final String SYSTEM = resource(VERSION + ".txt");
    private static final Object SCHEMA = Json.parse(resource("findings-v1.json"));

    private static String resource(String name) {
        try (var input = LlmPrompt.class.getResourceAsStream("/llm/" + name)) {
            return new String(Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Missing LLM resources", e);
        }
    }

    static String body(String model, boolean cloud, String json) {
        String user = "<review-data>\n" + json.replace("<", "\\u003c").replace(">", "\\u003e") + "\n</review-data>";
        var request = new LinkedHashMap<String, Object>();
        request.put("model", model);
        request.put("messages", List.of(Map.of("role", "system", "content", SYSTEM),
                Map.of("role", "user", "content", user)));
        request.put("response_format", Map.of("type", "json_schema", "json_schema",
                Map.of("name", "code_review", "strict", true, "schema", cloud ? SCHEMA : LOCAL_SCHEMA)));
        request.put("max_completion_tokens", OUTPUT_TOKENS);
        if (cloud) request.put("store", false);
        else request.put("temperature", 0);
        return Json.write(request);
    }

    // Some local grammars ignore minimum/maximum for floating-point values.
    private static final Object LOCAL_SCHEMA = localSchema();

    @SuppressWarnings("unchecked")
    private static Object localSchema() {
        Object root = Json.parse(resource("findings-v1.json"));
        Map<String,Object> node = (Map<String,Object>) root;
        for (String key : List.of("properties", "findings", "items", "properties")) {
            node = (Map<String,Object>) node.get(key);
        }
        node.put("confidence",Map.of("type","number","enum",
                List.of(0.0,0.1,0.2,0.3,0.4,0.5,0.6,0.7,0.75,0.8,0.85,0.9,0.95,1.0)));
        return root;
    }

    static String hash(String data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(data.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
