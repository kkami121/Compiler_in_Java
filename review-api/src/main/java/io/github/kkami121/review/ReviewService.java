package io.github.kkami121.review;

import jakarta.annotation.PreDestroy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.*;

@Service
class ReviewService {
    private final Settings settings;
    private final ReviewStore store;
    private final PayloadCipher cipher;
    private final WorkerProcess worker;
    private final LlmPipeline llm;
    private final ExecutorService pool;
    private final Semaphore slots;

    ReviewService(Settings settings, ReviewStore store, PayloadCipher cipher, WorkerProcess worker, LlmPipeline llm) {
        this.settings = settings;
        this.store = store;
        this.cipher = cipher;
        this.worker = worker;
        this.llm = llm;
        slots = new Semaphore(settings.workers());
        pool = Executors.newFixedThreadPool(settings.workers());
    }

    @PreDestroy void close() { pool.shutdownNow(); }

    // GitHub jobs share the encrypted queue, worker limits, LLM and result format with /v1/reviews.
    void enqueueGithub(UUID id, String owner, byte[] body, int retention) {
        if (body.length > settings.maxBodyBytes()) throw new ApiError(413, "BODY_TOO_LARGE");
        var input = ReviewInput.parse(body, settings.maxFiles(), settings.maxFileBytes());
        // LlmPipeline authorizes the installation immediately before using a model.
        // A disallowed provider must leave the rule results available.
        store.insert(id, owner, input, cipher.encrypt(id, body), retention);
    }

    boolean submit(UUID id, String hash, byte[] body) {
        ReviewInput input = ReviewInput.parse(body, settings.maxFiles(), settings.maxFileBytes());
        llm.settings().authorize(input.llm(), hash);
        if (!input.llm().equals("off") || input.files().size() > settings.syncFiles()
                || body.length > settings.syncBytes() || !slots.tryAcquire()) {
            store.insert(id, hash, input, cipher.encrypt(id, body));
            return false;
        }
        try {
            store.insert(id, hash, input, null);
            execute(new ReviewStore.Job(id, 1, null, hash), body);
            return true;
        } finally {
            slots.release();
        }
    }

    @Scheduled(fixedDelay = 250)
    void poll() {
        while (slots.tryAcquire()) {
            boolean submitted = false;
            try {
                ReviewStore.Job job = store.claim();
                if (job == null) return;
                pool.execute(() -> {
                    try {
                        execute(job, null);
                    } finally {
                        slots.release();
                    }
                });
                submitted = true;
            } finally {
                if (!submitted) slots.release();
            }
        }
    }

    private void execute(ReviewStore.Job job, byte[] raw) {
        try {
            byte[] data = raw == null ? cipher.decrypt(job.id(), job.payload()) : raw;
            String output = worker.analyze(data, settings.timeoutMs());
            if (raw == null) {
                ReviewInput input = ReviewInput.parse(data, settings.maxFiles(), settings.maxFileBytes());
                if (!input.llm().equals("off")) {
                    if (!store.beginLlm(job, llm.settings().timeoutSeconds())) return;
                    output = llm.enrich(job.hash(), input, output);
                }
            }
            store.finish(job, output, null);
        } catch (ApiError failure) {
            if (raw == null && failure.status == 503 && job.attempt() < 3 && store.retry(job)) return;
            store.finish(job, null, failure.getMessage());
            if (raw != null) throw failure;
        }
    }

    @Scheduled(fixedDelay = 1000)
    void recover() { store.recover(); }

    @Scheduled(fixedDelay = 60000)
    void purge() { store.purge(); }
}
