package io.github.kkami121.review;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Map;
import java.util.Set;

@Component
@ConditionalOnProperty(name="review.github.enabled", havingValue="true")
class GithubWorker {
    private final GithubJobs jobs;
    private final GithubClient client;
    private final Settings settings;
    private final ReviewStore reviews;

    GithubWorker(GithubJobs jobs, GithubClient client, Settings settings, ReviewStore reviews) {
        this.jobs = jobs;
        this.client = client;
        this.settings = settings;
        this.reviews = reviews;
    }

    @Scheduled(fixedDelay=750)
    void poll() {
        var job = jobs.claim();
        if (job == null) return;
        GithubClient.Session api = null;
        Long check = job.check();
        try {
            api = client.open(job);
            JsonNode pr = api.get(job.pull());
            if (!api.current(pr) || job.attempt()>3) {
                close(api,check,"cancelled","PR이 변경되었거나 작업 시도 횟수를 초과했습니다.");
                jobs.finish(job,"cancelled");
                return;
            }
            if (job.context()==null) {
                if (check==null) {
                    check = api.startCheck();
                    if (check<=0) throw new IOException("Missing check id");
                    jobs.check(job,check);
                }
                var prepared = GithubChanges.prepare(job,api,pr,settings);
                if (!jobs.active(job) || !api.current(api.get(job.pull()))) {
                    close(api,check,"cancelled","검토 중 PR 또는 설치 상태가 바뀌었습니다.");
                    jobs.finish(job,"cancelled");
                    return;
                }
                jobs.enqueue(job,prepared.context(),prepared.body());
                return;
            }
            if (job.attempt()>1 && "completed".equals(api.get("/check-runs/"+check).path("status").asString(""))) {
                jobs.finish(job,"completed");
                return;
            }
            var context = GithubClient.JSON.readTree(job.context());
            JsonNode result = GithubClient.JSON.createObjectNode();
            if (!context.path("ranges").isEmpty()) {
                result = GithubClient.JSON.readTree(reviews.get(job.id(),job.owner(),false));
                if (!"completed".equals(result.path("status").asString()))
                    throw new IllegalStateException("Review did not complete");
            }
            Set<String> seen = result.path("findings").isEmpty() ? Set.of() : GithubReport.seen(api,job.pull());
            var report = new GithubReport(context,result,api.marker(),seen);
            if (!jobs.active(job) || !api.current(api.get(job.pull()))) {
                close(api,check,"cancelled","결과 게시 전 PR 또는 설치 상태가 바뀌었습니다.");
                jobs.finish(job,"cancelled");
                return;
            }
            report.publish(api,job);
            jobs.finish(job,"completed");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            jobs.retry(job);
        } catch (IOException | GeneralSecurityException | RuntimeException error) {
            if (error instanceof IOException && job.attempt()<3) {
                jobs.retry(job);
                return;
            }
            // Exceptions may contain untrusted source, credentials or GitHub response bodies.
            String reason = error instanceof GithubClient.Failure failure ? "GitHub HTTP " + failure.status
                    : error instanceof ApiError failure ? failure.getMessage() : "설정, 파일 형식과 분석 상태를 확인하세요.";
            if (api!=null) close(api,check,"failure",reason);
            jobs.finish(job,"failed");
        }
    }

    private void close(GithubClient.Session api, Long check, String conclusion, String summary) {
        if (check==null) return;
        try {
            api.write("PATCH","/check-runs/"+check, Map.of("status","completed","conclusion",conclusion,
                    "output",Map.of("title","리뷰 중단","summary",summary)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException ignored) {
            // A suspended installation can no longer update its check.
        }
    }
}
