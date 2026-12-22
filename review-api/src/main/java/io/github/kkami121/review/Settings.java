package io.github.kkami121.review;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.List;

@ConfigurationProperties("review")
record Settings(List<String> keyHashes, String queueKey, String webhookUrl, String webhookSecret,
                int requestsPerMinute, int maxFiles, int maxFileBytes, int maxBodyBytes,
                int syncFiles, int syncBytes, int timeoutMs, int workers, int queueTtlSeconds, int retentionHours,
                boolean deleteOnClaim, String metricsKeyHash) {
    Settings {
        if (keyHashes == null || keyHashes.isEmpty() || keyHashes.stream().anyMatch(h -> !h.matches("[a-f0-9]{64}"))
                || !queueKey.matches("[0-9a-fA-F]{64}")) {
            throw new IllegalArgumentException("Configure key hashes and a 32-byte hex queue key");
        }
        if (!metricsKeyHash.isEmpty() && (!metricsKeyHash.matches("[a-f0-9]{64}") || keyHashes.contains(metricsKeyHash))) {
            throw new IllegalArgumentException("Use a separate metrics key hash");
        }
        if (requestsPerMinute < 1 || maxFiles < 1 || maxFileBytes < 1 || maxBodyBytes < 1
                || maxBodyBytes > 64 * 1024 * 1024 || syncFiles < 0 || syncBytes < 0 || timeoutMs < 1
                || workers < 1 || queueTtlSeconds < 1 || retentionHours < 1) {
            throw new IllegalArgumentException("Invalid review limits");
        }
        if (!webhookUrl.isBlank()) {
            URI uri = URI.create(webhookUrl);
            boolean loopback = "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost());
            if (uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                    || (!loopback && !"https".equals(uri.getScheme())) || webhookSecret.length() < 32) {
                throw new IllegalArgumentException("Configure a trusted HTTPS webhook and a signing secret");
            }
        }
    }

    @Override public String toString() { return "Review settings (redacted)"; }
}
