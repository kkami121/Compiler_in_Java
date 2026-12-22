package io.github.kkami121.review;

import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.*;

final class GithubReport {
    private final List<Map<String,Object>> annotations = new ArrayList<>();
    private final List<Map<String,Object>> comments = new ArrayList<>();
    private final StringBuilder summary = new StringBuilder();
    private final String conclusion;
    private final String title;

    static String literal(String value) {
        String safe = value.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").replace('@','＠')
                .replace('<','‹').replace('>','›').replace((char)96,'ˋ').replace('|','｜');
        return (char)96 + safe + (char)96;
    }

    private static int anchor(JsonNode ranges, JsonNode item) {
        int start = item.path("line").asInt();
        int end = item.path("endLine").asInt(start);
        for (var range : ranges) {
            int first = range.get(0).asInt();
            if (first <= end && start <= range.get(1).asInt()) return Math.max(start,first);
        }
        return 0;
    }

    GithubReport(JsonNode context, JsonNode review, String marker, Set<String> seen) {
        int count = context.path("ranges").size();
        JsonNode info = review.path("summary");
        boolean incomplete = !info.path("complete").asBoolean(false);
        boolean failed = count>0 && !info.path("passed").asBoolean(false);
        conclusion = failed ? "failure" : incomplete ? "neutral" : "success";
        title = count==0 ? "검사 대상 없음" : failed ? "검토 필요" : incomplete ? "검사 미완료" : "검사한 규칙 기준 통과";
        int missing = context.path("missing").asInt();
        int skipped = context.path("skipped").size();
        summary.append("검사 ").append(count).append("개 · 생략 ").append(skipped + missing)
                .append("개 · AI ").append(context.path("mode").asString()).append("\n\n");
        if (count>0) {
            summary.append("규칙 기준 ").append(info.path("failOn").asString()).append(" · 검사 완료 ")
                    .append(!incomplete).append("\n\n");
            if (review.has("llm")) {
                summary.append("AI 상태 ").append(review.at("/llm/status").asString())
                        .append(" · 생략 구간 ").append(review.at("/llm/skippedHunks").asInt(0))
                        .append(" · ").append(review.at("/llm/reason").asString("—")).append("\n\n");
            }
            summary.append("| 출처 | CRITICAL | HIGH | MEDIUM | LOW | INFO |\n|---|---:|---:|---:|---:|---:|\n");
            counts("규칙",info.path("severityCounts"));
            counts("AI 의견",info.path("llmSeverityCounts"));
            for (var file : review.path("files")) {
                if (file.path("errors").asInt(0)>0) summary.append("\n구문·어휘 오류 ")
                        .append(literal(file.path("path").asString())).append("\n");
            }
        }
        int total = 0;
        int deferred = 0;
        for (var row : review.path("findings")) {
            String path = row.path("path").asString();
            int line = anchor(context.path("ranges").path(path),row);
            if (line==0) continue;
            total++;
            boolean ai = "llm".equals(row.path("source").asString());
            String cwe = row.path("cwe").asString("");
            String tag = ai ? "AI 리뷰 · 모델 신뢰도 " + row.path("confidence").asDouble()
                    : "규칙 " + row.path("ruleId").asString() + (cwe.isBlank() ? "" : " · " + cwe);
            String level = row.path("severity").asString();
            String message = row.path("message").asString();
            String fix = row.path("remediation").asString("");
            if (annotations.size()<50) {
                String annotation = switch (level) {
                    case "HIGH", "CRITICAL" -> "failure";
                    case "MEDIUM" -> "warning";
                    default -> "notice";
                };
                annotations.add(Map.of("path",path,"start_line",line,"end_line",line,
                        "annotation_level",annotation,"title","[" + tag + "] " + level,
                        "message",message + (fix.isBlank() ? "" : "\n수정 제안 " + fix)));
            }
            String id = marker + row.path("fingerprint").asString() + " -->";
            if (!seen.add(id)) continue;
            if (comments.size()>=20) { deferred++; continue; }
            String body = id + "\n**[" + tag + "]** · " + level + "\n\n" + literal(message)
                    + (fix.isBlank() ? "" : "\n\n**수정 제안** " + literal(fix));
            comments.add(Map.of("path",path,"line",line,"side","RIGHT","body",body));
        }
        summary.append("\n변경 줄 지적 ").append(total).append("건 · 주석 ").append(annotations.size())
                .append("건 · 댓글 한도 초과 ").append(deferred).append("건\n");
        if (missing>0) summary.append("\nGitHub 파일 목록 제한으로 경로 미확인 ").append(missing).append("개\n");
        if (skipped>0) summary.append("\n### 생략한 파일\n");
        for (var entry : context.path("skipped").properties()) {
            if (summary.length()>17500) { summary.append("\n목록 길이 제한으로 나머지 경로 생략\n"); break; }
            summary.append("- ").append(literal(entry.getKey())).append(" · ").append(entry.getValue().asString()).append("\n");
        }
    }

    private void counts(String name, JsonNode values) {
        summary.append("| ").append(name).append(" |");
        for (String level : List.of("CRITICAL","HIGH","MEDIUM","LOW","INFO"))
            summary.append(" ").append(values.path(level).asInt(0)).append(" |");
        summary.append("\n");
    }

    static Set<String> seen(GithubClient.Session api, String pull) throws IOException, InterruptedException {
        Set<String> ids = new HashSet<>();
        for (int page=1; page<=30; page++) {
            JsonNode rows = api.get(pull + "/comments?per_page=100&page=" + page);
            for (JsonNode row : rows) {
                String text = row.path("body").asString("");
                if ("Bot".equals(row.at("/user/type").asString("")) && text.startsWith(api.marker()))
                    ids.add(text.split("\n",2)[0]);
            }
            if (rows.size()<100) return ids;
        }
        throw new IOException("Too many review comments");
    }

    void publish(GithubClient.Session api, GithubJobs.Job job) throws IOException, InterruptedException {
        if (!comments.isEmpty()) {
            try {
                api.write("POST",job.pull()+"/reviews",Map.of("event","COMMENT","commit_id",job.head(),"comments",comments));
            } catch (GithubClient.Failure e) {
                if (e.status!=422) throw e;
                summary.append("\nGitHub가 줄 댓글 위치를 거부했습니다. 파일 주석을 확인하세요.\n");
            }
        }
        api.write("PATCH","/check-runs/"+job.check(), Map.of("status","completed","conclusion",conclusion,
                "output",Map.of("title",title,"summary",summary.toString(),"annotations",annotations)));
    }
}
