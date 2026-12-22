package io.github.kkami121.review;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.List;

@ConfigurationProperties("review.llm")
record LlmSettings(String localUrl, String localModel, String cloudModel, String cloudToken,
                   List<String> cloudKeys, double confidence, boolean block, int contextLines,
                   int maxTokens, int maxCalls, int timeoutSeconds, int cacheMinutes,
                   long monthlyTokens, long monthlyMicros, long inputMicros, long outputMicros) {
    LlmSettings {
        if (!Double.isFinite(confidence) || confidence < 0 || confidence > 1 || contextLines < 0 || contextLines > 50
                || maxTokens < 2048 || maxTokens > 65536 || maxCalls < 1 || maxCalls > 50
                || timeoutSeconds < 1 || timeoutSeconds > 240 || cacheMinutes < 0
                || monthlyTokens < 0 || monthlyMicros < 0 || inputMicros < 0 || outputMicros < 0
                || inputMicros > 1000000 || outputMicros > 1000000) {
            throw new IllegalArgumentException("Invalid LLM limits");
        }
        if (!localUrl.isBlank()) {
            URI endpoint = URI.create(localUrl);
            if (!List.of("http","https").contains(endpoint.getScheme()) || endpoint.getHost() == null
                    || endpoint.getUserInfo() != null || localModel.isBlank() || localModel.contains("cloud")) {
                throw new IllegalArgumentException("Configure a trusted local endpoint and local model");
            }
        }
        if (cloudKeys != null && cloudKeys.stream().anyMatch(k -> !k.matches("[a-f0-9]{64}"))) {
            throw new IllegalArgumentException("Invalid cloud key hash");
        }
    }

    void authorize(String mode, String hash) {
        if (mode.equals("cloud")) {
            String allowedKey = hash.startsWith("github:") ? LlmPrompt.hash(hash) : hash;
            if (cloudKeys == null || !cloudKeys.contains(allowedKey)) throw new ApiError(403, "CLOUD_FORBIDDEN");
            if (cloudToken.isBlank() || cloudModel.isBlank() || inputMicros == 0 || outputMicros == 0) {
                throw new ApiError(422, "CLOUD_NOT_CONFIGURED");
            }
        }
        if (mode.equals("local") && localUrl.isBlank()) throw new ApiError(422, "LOCAL_NOT_CONFIGURED");
    }

    @Override public String toString() { return "LLM settings (redacted)"; }
}
