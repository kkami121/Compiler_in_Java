package io.github.kkami121.review;

import io.github.kkami121.codeanalyzer.analysis.AnalysisConfig;
import io.github.kkami121.codeanalyzer.analysis.DiffParser;
import io.github.kkami121.codeanalyzer.json.Json;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.util.*;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

final class GithubChanges {
    private static final Pattern RISK = Pattern.compile(
            "(?i)auth|login|oauth|session|permission|crypto|sql|select |execute|upload|deserialize|eval\\(");
    private record Candidate(String path, String sha, String patch, int additions, int risk) {}
    record Prepared(byte[] body, String context) {}

    private static String decode(JsonNode file, int limit) throws IOException {
        if (!"base64".equals(file.path("encoding").asString("")) || file.path("size").asLong(0) > limit)
            throw new IOException("Unsupported file");
        byte[] raw = Base64.getMimeDecoder().decode(file.path("content").asString(""));
        if (raw.length > limit) throw new IOException("Oversized file");
        return UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString();
    }

    static Map<?,?> yaml(String text) {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        options.setNestingDepthLimit(6);
        options.setCodePointLimit(32768);
        Object parsed = new Yaml(new SafeConstructor(options)).load(text);
        if (parsed == null) return Map.of();
        if (!(parsed instanceof Map<?,?> config)) throw new IllegalArgumentException("Invalid YAML mapping");
        AnalysisConfig.parse(Json.write(config));
        return config;
    }

    private static Map<?,?> config(GithubClient.Session api, String base) throws IOException, InterruptedException {
        try {
            JsonNode file = api.get("/contents/.codeanalyzer.yml?ref=" + base);
            if (!"file".equals(file.path("type").asString(""))) throw new IOException("Invalid config");
            return yaml(decode(file,32768));
        } catch (GithubClient.Failure e) {
            if (e.status == 404) return Map.of();
            throw e;
        }
    }

    static int risk(String path, String patch) {
        int score = RISK.matcher(path).find() ? 2 : 0;
        for (String line : patch.split("\n")) {
            if (!line.startsWith("+")) continue;
            if (ReviewHunks.sensitive(line)) return score + 8;
            if (RISK.matcher(line).find()) score |= 4;
        }
        return score;
    }

    static Prepared prepare(GithubJobs.Job job, GithubClient.Session api, JsonNode pr, Settings settings)
            throws IOException, InterruptedException {
        long deadline = System.nanoTime() + java.time.Duration.ofMinutes(4).toNanos();
        var config = config(api,job.base());
        AnalysisConfig policy = AnalysisConfig.parse(Json.write(config));
        Map<String,String> skipped = new LinkedHashMap<>();
        List<Candidate> candidates = new ArrayList<>();
        int listed = 0;
        for (int page=1; page<=30; page++) {
            if (System.nanoTime()>deadline) break;
            var rows = api.get(job.pull() + "/files?per_page=100&page=" + page);
            if (!rows.isArray()) throw new IOException("Expected changed files");
            for (var file : rows) {
                listed++;
                String path = file.path("filename").asString("");
                String sha = file.path("sha").asString("");
                String patch = file.path("patch").asString("");
                String reason = null;
                if (path.length()>1024 || path.matches("(?s).*[:\\\\\\p{Cntrl}].*")
                        || Arrays.stream(path.split("/",-1)).anyMatch(p -> p.isBlank() || p.equals("..") || p.equals(".")))
                    reason = "경로 형식";
                else if (!path.matches("(?i).+\\.(java|pyw?)")) reason = "규칙 미지원";
                else if (policy.excludes(path)) reason = "설정 제외";
                else if (file.path("additions").asInt(0)==0) reason = "추가 줄 없음";
                else if (!sha.matches("[0-9a-f]{40}") || !patch.startsWith("@@ ")) reason = "패치 없음";
                else if (patch.getBytes(UTF_8).length > settings.maxBodyBytes()) reason = "패치 크기 제한";
                if (reason != null) skipped.put(path,reason);
                else candidates.add(new Candidate(path,sha,patch,file.path("additions").asInt(),risk(path,patch)));
            }
            if (rows.size()<100) break;
        }
        candidates.sort(Comparator.comparingInt(Candidate::risk).reversed().thenComparing(Candidate::path));
        boolean fork = pr.at("/head/repo/id").asLong(0) != job.repositoryId();
        String mode = fork ? "off" : job.mode();
        List<Object> files = new ArrayList<>();
        Map<String,Object> body = Map.of("repository",job.repository(),"base",job.base(),"head",job.head(),
                "options",Map.of("scope","changed","llm",mode,"config",config),"files",files);
        int budget = settings.maxBodyBytes() - Json.write(body).getBytes(UTF_8).length;
        Map<String,List<List<Integer>>> ranges = new LinkedHashMap<>();
        for (Candidate file : candidates) {
            String path = file.path();
            if (System.nanoTime()>deadline) {
                skipped.put(path,"수집 시간 제한");
                continue;
            }
            if (files.size() >= settings.maxFiles()) {
                skipped.put(path,"파일 수 제한");
                continue;
            }
            if (file.patch().length() > budget) {
                skipped.put(path,"요청 크기 제한");
                continue;
            }
            DiffParser diff;
            try {
                diff = DiffParser.parse("--- a/" + path + "\n+++ b/" + path + "\n" + file.patch() + "\n");
                int added = diff.ranges(path).entrySet().stream().mapToInt(e->e.getValue()-e.getKey()+1).sum();
                if (!diff.paths().equals(Set.of(path)) || added!=file.additions())
                    throw new IllegalArgumentException();
            } catch (IllegalArgumentException e) {
                skipped.put(path,"패치 불완전");
                continue;
            }
            // Immutable blob SHA from GitHub, never a URL supplied by the webhook or PR.
            JsonNode blob;
            try {
                blob = api.get("/git/blobs/" + file.sha());
            } catch (GithubClient.Failure e) {
                if (e.status != 404 && e.status != 413 && e.status != 422) throw e;
                skipped.put(path,"파일 조회 불가");
                continue;
            }
            String content;
            try {
                content = decode(blob, settings.maxFileBytes());
            } catch (CharacterCodingException e) {
                skipped.put(path,"UTF-8 아님");
                continue;
            } catch (IOException e) {
                skipped.put(path,"파일 크기 또는 형식 제한");
                continue;
            }
            if (content.indexOf('\0')>=0 || diff.ranges(path).lastEntry().getValue()>content.lines().count()) {
                skipped.put(path,"파일과 패치 불일치");
                continue;
            }
            var entry = Map.of("path",path,"content",content,"patch",file.patch());
            int size = Json.write(entry).getBytes(UTF_8).length + 1;
            if (size > budget) {
                skipped.put(path,"요청 크기 제한");
                continue;
            }
            budget -= size;
            files.add(entry);
            ranges.put(path,diff.ranges(path).entrySet().stream().map(r->List.of(r.getKey(),r.getValue())).toList());
        }
        int missing = Math.max(0,pr.path("changed_files").asInt(listed)-listed);
        return new Prepared(files.isEmpty() ? null : Json.write(body).getBytes(UTF_8),
                Json.write(Map.of("skipped",skipped,"ranges",ranges,"missing",missing,"mode",mode)));
    }
}
