package io.github.kkami121.review;

import io.github.kkami121.codeanalyzer.json.Json;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;

/** Fixed, aggregate fields only. Never collect URI, repository, API key or request content as labels. */
@Component
final class ReviewMetrics implements Filter {
    private final JdbcTemplate db;
    private long requests, clientErrors, serverErrors, elapsedNanos;

    ReviewMetrics(JdbcTemplate db) { this.db = db; }

    @Override public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        var request = (HttpServletRequest) req;
        String path = request.getServletPath();
        if (!(path.startsWith("/v1/") || path.equals("/github/webhook"))
                || path.equals("/v1/metrics") || path.equals("/v1/health")) {
            chain.doFilter(req, res);
            return;
        }
        long start = System.nanoTime();
        int status = 500;
        try {
            chain.doFilter(req, res);
            status = ((HttpServletResponse) res).getStatus();
        } finally {
            record(status, System.nanoTime() - start);
        }
    }

    private synchronized void record(int status, long elapsed) {
        requests++;
        elapsedNanos += elapsed;
        if (status >= 500) serverErrors++;
        else if (status >= 400) clientErrors++;
    }

    private synchronized Map<String,Object> http() {
        return Map.of("requests", requests, "clientErrors", clientErrors, "serverErrors", serverErrors,
                "failureRate", requests == 0 ? 0d : (double) serverErrors / requests,
                "meanMs", requests == 0 ? 0d : elapsedNanos / (requests * 1_000_000d));
    }

    String snapshot() {
        var jobs = db.queryForObject("""
                SELECT count(*), count(*) FILTER (WHERE status IN ('failed','timed_out')),
                       count(*) FILTER (WHERE status='timed_out'),
                       coalesce(avg(extract(epoch FROM finished_at-created_at)*1000),0)
                FROM review_jobs WHERE finished_at>=now()-interval '1 hour'
                """, (rs,n) -> Map.of("finished",rs.getLong(1),"failed",rs.getLong(2),
                "timedOut",rs.getLong(3),"meanMs",rs.getDouble(4),
                "failureRate",rs.getLong(1)==0 ? 0d : rs.getDouble(2)/rs.getLong(1)));
        var month = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1);
        var usage = db.queryForObject("""
                SELECT coalesce(sum(tokens),0),coalesce(sum(cost_micros),0)
                FROM review_llm_usage WHERE month_start=?
                """, (rs,n) -> Map.of("monthStartUtc",month.toString(),"tokens",rs.getLong(1),
                "costMicrosUsd",rs.getLong(2)), month);
        return Json.write(Map.of("httpSinceStart",http(),"reviewsLastHour",jobs,"llmMonth",usage));
    }
}
