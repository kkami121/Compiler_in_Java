package io.github.kkami121.review;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
class ReviewStore {
    record Job(UUID id, int attempt, byte[] payload, String hash) {}
    record Notification(UUID id, String status, int attempt) {}

    private final JdbcTemplate db;
    private final Settings settings;

    ReviewStore(JdbcTemplate db, Settings settings) {
        this.db = db;
        this.settings = settings;
    }

    void checkHealth() {
        db.queryForObject("SELECT 1", Integer.class);
    }

    boolean consume(String hash) {
        return db.update("""
                INSERT INTO review_usage(key_hash, bucket, requests) VALUES (?, date_trunc('minute',now()), 1)
                ON CONFLICT (key_hash,bucket) DO UPDATE SET requests=review_usage.requests+1
                WHERE review_usage.requests < ?
                """, hash, settings.requestsPerMinute()) == 1;
    }

    void insert(UUID id, String hash, ReviewInput input, byte[] encrypted) {
        insert(id, hash, input, encrypted, null);
    }

    void insert(UUID id, String hash, ReviewInput input, byte[] encrypted, Integer retention) {
        boolean queued = encrypted != null;
        db.update("""
                INSERT INTO review_jobs(id,key_hash,repository,base_sha,head_sha,status,attempts,payload,
                                        payload_expires,lease_until,retention_hours)
                VALUES (?,?,?,?,?,?,?,?,CASE WHEN ? THEN now()+? * interval '1 second' END,
                        CASE WHEN NOT ? THEN now()+? * interval '1 millisecond' END,?)
                """, id, hash, input.repository(), input.base(), input.head(), queued ? "queued" : "running",
                queued ? 0 : 1, encrypted, queued, settings.queueTtlSeconds(), queued, leaseMillis(), retention);
    }

    private long leaseMillis() {
        return settings.timeoutMs() + 15000L;
    }

    Job claim() {
        return db.query("""
                WITH picked AS (SELECT id,payload FROM review_jobs
                    WHERE status='queued' AND available_at<=now() AND payload_expires>now()
                    ORDER BY available_at,created_at LIMIT 1 FOR UPDATE SKIP LOCKED)
                UPDATE review_jobs j SET status='running',attempts=attempts+1,
                    lease_until=now()+? * interval '1 millisecond',
                    payload=CASE WHEN ? THEN NULL ELSE j.payload END,
                    payload_expires=CASE WHEN ? THEN NULL ELSE j.payload_expires END
                FROM picked WHERE j.id=picked.id
                RETURNING j.id,j.attempts,picked.payload,j.key_hash
                """, (rs, n) -> new Job(rs.getObject(1, UUID.class), rs.getInt(2), rs.getBytes(3), rs.getString(4)),
                leaseMillis(),settings.deleteOnClaim(),settings.deleteOnClaim()).stream().findFirst().orElse(null);
    }

    boolean beginLlm(Job job, int timeoutSeconds) {
        // Do not replay a possibly billable model call if the service crashes.
        return db.update("""
                UPDATE review_jobs SET payload=NULL,payload_expires=NULL,lease_until=now()+? * interval '1 second'
                WHERE id=? AND status='running' AND attempts=? AND
                    (payload_expires>now() OR (? AND payload IS NULL AND payload_expires IS NULL))
                """, timeoutSeconds + 30, job.id(), job.attempt(),settings.deleteOnClaim()) == 1;
    }

    boolean retry(Job job) {
        return db.update("""
                UPDATE review_jobs SET status='queued',lease_until=NULL,available_at=now()+interval '1 second'
                WHERE id=? AND status='running' AND attempts=? AND payload IS NOT NULL AND payload_expires>now()
                """, job.id(), job.attempt()) == 1;
    }

    void finish(Job job, String output, String error) {
        String status = error == null ? "completed" : error.equals("ANALYSIS_TIMEOUT") ? "timed_out" : "failed";
        db.update("""
                UPDATE review_jobs SET status=?, result=data.doc->'result',sarif=data.doc->'sarif',
                    payload=NULL,payload_expires=NULL,lease_until=NULL,finished_at=now(),error_code=?,
                    notify_at=CASE WHEN ? AND retention_hours IS NULL THEN now() END
                FROM (SELECT ?::jsonb AS doc) data
                WHERE id=? AND status='running' AND attempts=?
                """, status, error, notifications(), output, job.id(), job.attempt());
    }

    String history(String hash) {
        return db.queryForObject("""
                SELECT COALESCE(jsonb_agg(entry ORDER BY created_at DESC, id DESC), '[]'::jsonb)::text
                FROM (
                    SELECT created_at, id, jsonb_build_object(
                        'id', id, 'createdAt', created_at, 'status', status, 'repository', repository,
                        'path', result->'files'->0->>'path', 'fileCount', jsonb_array_length(result->'files'),
                        'summary', result->'summary', 'llm', result->'llm'->>'mode'
                    ) AS entry
                    FROM review_jobs WHERE key_hash=?
                        AND (finished_at IS NULL OR finished_at>now()-coalesce(retention_hours,?) * interval '1 hour')
                    ORDER BY created_at DESC, id DESC LIMIT 50
                ) recent
                """, String.class, hash, settings.retentionHours());
    }

    String get(UUID id, String hash, boolean sarif) {
        List<String> rows = db.query("""
                SELECT CASE WHEN ? THEN sarif ELSE
                  jsonb_build_object('id',id,'status',status,'error',error_code,'repository',repository,
                                     'base',base_sha,'head',head_sha) || coalesce(result,'{}'::jsonb) END
                FROM review_jobs WHERE id=? AND key_hash=?
                  AND (finished_at IS NULL OR finished_at>now()-coalesce(retention_hours,?) * interval '1 hour')
                """, (rs, n) -> rs.getString(1), sarif, id, hash, settings.retentionHours());
        if (rows.isEmpty()) throw new ApiError(404, "REVIEW_NOT_FOUND");
        if (rows.get(0) == null) throw new ApiError(409, "RESULT_UNAVAILABLE");
        return rows.get(0);
    }

    void recover() {
        db.update("""
                UPDATE review_jobs SET status='failed',finished_at=now(),payload=NULL,lease_until=NULL,
                    payload_expires=NULL,error_code=CASE WHEN payload_expires<=now() THEN 'PAYLOAD_EXPIRED'
                        ELSE 'WORKER_LOST' END,notify_at=CASE WHEN ? AND retention_hours IS NULL THEN now() END
                WHERE (status IN ('queued','running') AND payload_expires<=now())
                   OR (status='running' AND lease_until<=now() AND (payload IS NULL OR attempts>=3))
                """, notifications());
        db.update("""
                UPDATE review_jobs SET status='queued',lease_until=NULL
                WHERE status='running' AND lease_until<=now() AND attempts<3 AND payload_expires>now()
                """);
    }

    void purge() {
        db.update("DELETE FROM review_jobs WHERE finished_at<=now()-coalesce(retention_hours,?) * interval '1 hour'", settings.retentionHours());
        db.update("DELETE FROM github_reviews WHERE finished_at<=now()-retention_hours * interval '1 hour'");
        db.update("DELETE FROM review_usage WHERE bucket<now()-interval '30 days'");
    }

    private boolean notifications() {
        return !settings.webhookUrl().isBlank();
    }

    Notification nextNotification() {
        if (!notifications()) return null;
        return db.query("""
                UPDATE review_jobs SET notify_attempts=notify_attempts+1,
                    notify_at=CASE WHEN notify_attempts<2 THEN now()+interval '15 seconds' END
                WHERE id=(SELECT id FROM review_jobs WHERE notify_at<=now()
                          ORDER BY notify_at LIMIT 1 FOR UPDATE SKIP LOCKED)
                RETURNING id,status,notify_attempts
                """, (rs,n) -> new Notification(rs.getObject(1,UUID.class), rs.getString(2), rs.getInt(3)))
                .stream().findFirst().orElse(null);
    }

    void delivered(Notification notice) {
        db.update("UPDATE review_jobs SET notify_at=NULL WHERE id=? AND notify_attempts=?",
                notice.id(), notice.attempt());
    }
}
