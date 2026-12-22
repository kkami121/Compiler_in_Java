package io.github.kkami121.review;

import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
class WorkerProcess {
    private static final int OUTPUT_LIMIT = 16 * 1024 * 1024;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();

    @PreDestroy void close() { timer.shutdown(); }

    String analyze(byte[] body, int timeoutMs) {
        Process process;
        try {
            String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            String cp = System.getProperty("java.class.path");
            ProcessBuilder builder = new ProcessBuilder(javaBin, "-Xmx256m", "-XX:-HeapDumpOnOutOfMemoryError",
                    "-XX:ActiveProcessorCount=1", "-XX:-CreateCoredumpOnCrash");
            if (ReviewApplication.class.getResource("ReviewApplication.class").toString().startsWith("jar:")) {
                builder.command().addAll(java.util.List.of("-jar", cp, "--worker"));
            } else {
                builder.command().addAll(java.util.List.of("-cp", cp, ReviewEngine.class.getName()));
            }
            builder.environment().keySet().removeIf(key -> !key.equalsIgnoreCase("SystemRoot")
                    && !key.equalsIgnoreCase("TEMP") && !key.equalsIgnoreCase("TMP"));
            process = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException e) {
            throw new ApiError(503, "WORKER_UNAVAILABLE");
        }
        AtomicBoolean expired = new AtomicBoolean();
        ScheduledFuture<?> deadline = timer.schedule(() -> {
            expired.set(true);
            process.destroyForcibly();
        }, timeoutMs, TimeUnit.MILLISECONDS);
        try {
            try (var stdin = process.getOutputStream()) {
                stdin.write(body);
            }
            byte[] output = process.getInputStream().readNBytes(OUTPUT_LIMIT + 1);
            if (output.length > OUTPUT_LIMIT) throw new ApiError(413, "RESULT_TOO_LARGE");
            int status = process.waitFor();
            if (status == ReviewEngine.DEPTH_EXIT) throw new ApiError(413, "SOURCE_TOO_DEEP");
            if (status != 0 || output.length == 0) throw new IOException();
            return new String(output, StandardCharsets.UTF_8);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiError(503, "WORKER_INTERRUPTED");
        } catch (IOException e) {
            if (expired.get()) throw new ApiError(504, "ANALYSIS_TIMEOUT");
            throw new ApiError(503, "WORKER_FAILED");
        } finally {
            deadline.cancel(false);
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
