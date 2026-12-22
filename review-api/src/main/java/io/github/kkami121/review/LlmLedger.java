package io.github.kkami121.review;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneOffset;

@Component
class LlmLedger {
    private final JdbcTemplate db;
    private final LlmSettings settings;

    LlmLedger(JdbcTemplate db, LlmSettings settings) {
        this.db = db;
        this.settings = settings;
    }

    record Hold(String hash, LocalDate month, long tokens, long micros) {}

    long cost(boolean cloud, int in, int out) {
        return cloud ? (settings.inputMicros() * in + settings.outputMicros() * out + 999) / 1000 : 0;
    }

    Hold reserve(String hash, boolean cloud, int input, int output) {
        long tokens = (long) input + output;
        long micros = cost(cloud,input,output);
        LocalDate month = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1);
        if (tokens > settings.monthlyTokens() || micros > settings.monthlyMicros()) return null;
        int updated = db.update("""
                INSERT INTO review_llm_usage(key_hash,month_start,tokens,cost_micros) VALUES (?,?,?,?)
                ON CONFLICT (key_hash,month_start) DO UPDATE
                SET tokens=review_llm_usage.tokens+excluded.tokens,
                    cost_micros=review_llm_usage.cost_micros+excluded.cost_micros
                WHERE review_llm_usage.tokens+excluded.tokens<=?
                  AND review_llm_usage.cost_micros+excluded.cost_micros<=?
                """,hash,month,tokens,micros,settings.monthlyTokens(),settings.monthlyMicros());
        return updated == 1 ? new Hold(hash,month,tokens,micros) : null;
    }

    void settle(Hold hold, long tokens, long micros) {
        db.update("""
                UPDATE review_llm_usage SET tokens=tokens+?,cost_micros=cost_micros+?
                WHERE key_hash=? AND month_start=?
                """,tokens-hold.tokens(),micros-hold.micros(),hold.hash(),hold.month());
    }
}
