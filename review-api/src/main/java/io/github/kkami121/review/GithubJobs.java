package io.github.kkami121.review;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Repository
class GithubJobs {
    record Job(UUID id, long installation, long repositoryId, String repository, int number,
               String base, String head, int retention, String mode, Long check, String context,
               int attempt) {
        String owner() { return "github:" + installation + ":" + repositoryId; }
        String pull() { return "/pulls/" + number; }
        @Override public String toString() { return "GitHub review " + id; }
    }

    private final JdbcTemplate db;
    private final Settings settings;
    private final ReviewService reviews;

    GithubJobs(JdbcTemplate db, Settings settings, ReviewService reviews) {
        this.db = db;
        this.settings = settings;
        this.reviews = reviews;
    }

    @Transactional
    public void installation(long id, String event) {
        String state = switch (event) {
            case "deleted" -> "deleted";
            case "suspend" -> "suspended";
            case "created", "unsuspend" -> "active";
            default -> null;
        };
        if (state == null) return;
        db.update("""
                INSERT INTO github_installations(installation_id,state) VALUES (?,?)
                ON CONFLICT(installation_id) DO UPDATE SET state=excluded.state,changed_at=now()
                WHERE github_installations.state<>'deleted' AND ?<>'created'
                """, id, state, event);
        if (state.equals("active")) return;
        db.update("""
                DELETE FROM review_jobs j USING github_reviews g
                WHERE j.id=g.id AND g.installation_id=? AND (j.finished_at IS NULL OR ?)
                """, id, state.equals("deleted"));
        if (state.equals("deleted")) {
            db.update("DELETE FROM github_reviews WHERE installation_id=?", id);
            db.update("DELETE FROM github_policies WHERE installation_id=?", id);
            db.update("DELETE FROM review_llm_usage WHERE key_hash LIKE ?", "github:" + id + ":%");
        } else {
            db.update("""
                    UPDATE github_reviews SET state='cancelled',finished_at=now(),context=NULL
                    WHERE installation_id=? AND finished_at IS NULL
                    """, id);
        }
    }

    @Transactional
    public boolean accept(long installation, long repoId, String repo, int number, String base, String head) {
        // An installation may predate this server. Never reactivate it from a PR delivery.
        db.update("INSERT INTO github_installations VALUES (?,'active',now()) ON CONFLICT DO NOTHING", installation);
        String state = db.queryForObject("SELECT state FROM github_installations WHERE installation_id=? FOR SHARE",
                String.class, installation);
        if (!"active".equals(state)) return false;
        return db.update("""
                INSERT INTO github_reviews(id,installation_id,repository_id,repository,pr_number,base_sha,head_sha,retention_hours)
                VALUES (?,?,?,?,?,?,?,coalesce((SELECT retention_hours FROM github_policies
                    WHERE installation_id=? AND repository_id=?),?)) ON CONFLICT DO NOTHING
                """, UUID.randomUUID(), installation, repoId, repo, number, base, head,
                installation, repoId, settings.retentionHours()) == 1;
    }

    Job claim() {
        return db.query("""
                WITH candidate AS (
                    SELECT g.id,coalesce(p.llm,'off') AS mode FROM github_reviews g
                    JOIN github_installations i USING(installation_id)
                    LEFT JOIN github_policies p USING(installation_id,repository_id)
                    LEFT JOIN review_jobs j ON g.id=j.id
                    WHERE i.state='active' AND g.finished_at IS NULL AND g.available_at<=now()
                      AND (g.context IS NULL OR j.id IS NULL OR j.finished_at IS NOT NULL)
                    ORDER BY g.available_at LIMIT 1 FOR UPDATE OF g SKIP LOCKED
                )
                UPDATE github_reviews g SET attempts=attempts+1, available_at=now()+interval '10 minutes'
                FROM candidate c WHERE g.id=c.id RETURNING g.*,c.mode
                """, (rs,n) -> new Job(rs.getObject("id", UUID.class), rs.getLong("installation_id"),
                rs.getLong("repository_id"), rs.getString("repository"), rs.getInt("pr_number"),
                rs.getString("base_sha"), rs.getString("head_sha"), rs.getInt("retention_hours"),
                rs.getString("mode"), rs.getObject("check_id",Long.class), rs.getString("context"),
                rs.getInt("attempts"))).stream().findFirst().orElse(null);
    }

    boolean active(Job job) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM github_reviews WHERE id=? AND finished_at IS NULL AND attempts=?)
                """,Boolean.class,job.id(),job.attempt()));
    }

    void check(Job job, long check) {
        db.update("UPDATE github_reviews SET check_id=? WHERE id=? AND attempts=? AND finished_at IS NULL",
                check, job.id(), job.attempt());
    }

    @Transactional
    public void enqueue(Job job, String context, byte[] body) {
        String state = db.queryForObject("SELECT state FROM github_installations WHERE installation_id=? FOR SHARE",
                String.class,job.installation());
        if (!"active".equals(state)) return;
        if (db.update("""
                UPDATE github_reviews SET context=?::jsonb, state='waiting',attempts=0,available_at=now()
                WHERE id=? AND attempts=? AND finished_at IS NULL
                """, context,job.id(),job.attempt()) != 1) return;
        if (body != null) reviews.enqueueGithub(job.id(),job.owner(),body,job.retention());
    }

    void retry(Job job) {
        db.update("UPDATE github_reviews SET available_at=now()+interval '15 seconds' WHERE id=? AND attempts=?",
                job.id(),job.attempt());
    }

    void finish(Job job, String state) {
        db.update("""
                UPDATE github_reviews SET state=?,finished_at=now(),context=NULL
                WHERE id=? AND attempts=? AND finished_at IS NULL
                """,state,job.id(),job.attempt());
    }
}
