package io.github.kkami121.review;

import io.github.kkami121.codeanalyzer.Language;
import io.github.kkami121.codeanalyzer.analysis.AnalysisConfig;
import io.github.kkami121.codeanalyzer.analysis.DiffParser;
import io.github.kkami121.codeanalyzer.analysis.Severity;
import io.github.kkami121.codeanalyzer.json.Json;
import io.github.kkami121.codeanalyzer.parser.SyntaxTree;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.*;

record ReviewInput(String repository, String base, String head, List<File> files,
                   AnalysisConfig config, Severity threshold, String llm, boolean changed) {
    record File(String path, String content, DiffParser patch, String skipReason) {
        @Override public String toString() { return "Review file (redacted)"; }
    }

    static ReviewInput parse(byte[] bytes, int maxFiles, int maxFileBytes) {
        checkStructure(bytes);
        try {
            String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            Map<?, ?> body = object(Json.parse(json), "repository", "base", "head", "files", "options");
            if (!(body.get("files") instanceof List<?> entries) || entries.isEmpty()) {
                throw new ApiError(400, "FILES_REQUIRED");
            }
            if (entries.size() > maxFiles) throw new ApiError(413, "TOO_MANY_FILES");
            String repository = string(body, "repository", null);
            if (repository != null && !repository.matches("[a-zA-Z0-9_.-]{1,100}/[a-zA-Z0-9_.-]{1,100}")) {
                throw new ApiError(400, "INVALID_REPOSITORY");
            }
            Map<?, ?> options = body.containsKey("options")
                    ? object(body.get("options"), "scope", "llm", "failOn", "config") : Map.of();
            boolean changed = switch (string(options, "scope", "full")) {
                case "changed" -> true;
                case "full" -> false;
                default -> throw new ApiError(400, "INVALID_SCOPE");
            };
            String llm = string(options, "llm", "off");
            if (!Set.of("off", "local", "cloud").contains(llm)) throw new ApiError(400, "INVALID_LLM");
            AnalysisConfig config = options.containsKey("config")
                    ? AnalysisConfig.parse(Json.write(options.get("config"))) : AnalysisConfig.DEFAULT;
            Severity threshold = options.containsKey("failOn")
                    ? Severity.valueOf(string(options, "failOn", "").toUpperCase(Locale.ROOT))
                    : config.failOn() == null ? Severity.HIGH : config.failOn();
            Set<String> names = new HashSet<>();
            List<File> files = new ArrayList<>();
            for (Object entry : entries) {
                Map<?, ?> file = object(entry, "path", "content", "patch");
                String path = string(file, "path", "");
                if (path.isBlank() || path.length() > 1024 || path.matches("(?s).*[:\\\\\\p{Cntrl}].*")
                        || Arrays.stream(path.split("/", -1)).anyMatch(p -> p.isEmpty() || p.equals(".") || p.equals(".."))
                        || !names.add(path)) {
                    throw new ApiError(400, "INVALID_PATH");
                }
                String content = string(file, "content", null);
                if (content == null) throw new ApiError(400, "CONTENT_REQUIRED");
                if (content.getBytes(StandardCharsets.UTF_8).length > maxFileBytes) {
                    throw new ApiError(413, "FILE_TOO_LARGE");
                }
                String patch = string(file, "patch", null);
                String reason = null;
                if (config.excludes(path)) reason = "excluded";
                else if (!supported(path)) reason = "unsupported";
                else if (changed && (patch == null || patch.isBlank())) reason = "missing_patch";
                boolean reviewPatch = changed || (!llm.equals("off") && patch != null && !patch.isBlank());
                files.add(new File(path, content, reviewPatch && reason == null ? diff(path, patch, content) : null, reason));
            }
            return new ReviewInput(repository, sha(body, "base"), sha(body, "head"), files, config, threshold, llm, changed);
        } catch (CharacterCodingException | IllegalArgumentException e) {
            throw new ApiError(400, "INVALID_REQUEST");
        }
    }

    // Bound object allocation before decoding. UTF-8 continuation bytes cannot be ASCII delimiters.
    private static void checkStructure(byte[] bytes) {
        boolean quoted = false;
        int separators = 0;
        for (int i = 0; i < bytes.length; i++) {
            byte ch = bytes[i];
            if (quoted && ch == '\\') i++;
            else if (ch == '"') quoted = !quoted;
            else if (!quoted && (ch == '[' || ch == '{' || ch == ',' || ch == ':') && ++separators > 16384) {
                throw new ApiError(413, "REQUEST_TOO_COMPLEX");
            }
        }
    }

    private static boolean supported(String path) {
        try {
            return SyntaxTree.isSupported(Language.fromFileName(path));
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static DiffParser diff(String path, String patch, String content) {
        try {
            if (patch.startsWith("@@ ")) patch = "--- a/" + path + "\n+++ b/" + path + "\n" + patch;
            DiffParser diff = DiffParser.parse(patch);
            if (diff.paths().stream().anyMatch(p -> !p.equals(path))
                    || (!diff.ranges(path).isEmpty() && diff.ranges(path).lastEntry().getValue() > content.lines().count())) {
                throw new ApiError(400, "PATCH_MISMATCH");
            }
            return diff;
        } catch (IllegalArgumentException e) {
            throw new ApiError(400, "INVALID_PATCH");
        }
    }

    private static Map<?, ?> object(Object value, String... allowed) {
        if (!(value instanceof Map<?, ?> map) || !Set.of(allowed).containsAll(map.keySet())) {
            throw new ApiError(400, "INVALID_REQUEST");
        }
        return map;
    }

    private static String sha(Map<?, ?> obj, String key) {
        String value = string(obj, key, null);
        if (value != null && !value.matches("[a-fA-F0-9]{7,64}")) throw new ApiError(400, "INVALID_SHA");
        return value;
    }

    private static String string(Map<?, ?> obj, String key, String fallback) {
        if (!obj.containsKey(key)) return fallback;
        if (obj.get(key) instanceof String text) return text;
        throw new ApiError(400, "INVALID_REQUEST");
    }
}
