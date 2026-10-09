package ar.edu.utn.frc.tup.piv.llm.moderation.corpus;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.GroqSafeguardAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.OpenAiModerationAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * EP-08 / H05-04 — records the real answers of omni and the safeguard for every corpus case (golden + calibration)
 * into {@code src/test/resources/moderation/recorded/<provider>.jsonl}, so the report and the CI gate run
 * offline afterwards. <b>Runs only when the provider key is set</b>; otherwise it is skipped. The cases are
 * synthetic, so no student data leaves the service (D-6). The key never reaches a file or a log.
 *
 * <pre>
 * LLM_MODERATION_OMNI_API_KEY=... LLM_MODERATION_LLAMA_GUARD_API_KEY=... \
 *   ./mvnw -pl app test -Dtest=ModerationProviderRecorderTest -Djacoco.skip=true
 * </pre>
 *
 * Optional: {@code LLM_MODERATION_LLAMA_GUARD_MODEL} (default openai/gpt-oss-safeguard-20b) and
 * {@code MODERATION_RECORD_DELAY_MS} (pause between calls, default 2100 ms for Groq's free tier of 30 per minute).
 */
class ModerationProviderRecorderTest {

    private static final int RECORD_TIMEOUT_MS = 15_000; // recording measures answers, not latency
    private static final int ATTEMPTS = 4;
    private static final String SAFEGUARD_MODEL = env("LLM_MODERATION_LLAMA_GUARD_MODEL", "openai/gpt-oss-safeguard-20b");
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    @EnabledIfEnvironmentVariable(named = "LLM_MODERATION_OMNI_API_KEY", matches = ".+")
    void recordOmni() throws Exception {
        record(OpenAiModerationAdapter.PROVIDER, new OpenAiModerationAdapter(
                env("LLM_MODERATION_OMNI_URL", "https://api.openai.com"), System.getenv("LLM_MODERATION_OMNI_API_KEY"),
                env("LLM_MODERATION_OMNI_MODEL", "omni-moderation-latest"), RECORD_TIMEOUT_MS));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "LLM_MODERATION_LLAMA_GUARD_API_KEY", matches = ".+")
    void recordSafeguard() throws Exception {
        record(GroqSafeguardAdapter.PROVIDER, new GroqSafeguardAdapter(
                env("LLM_MODERATION_LLAMA_GUARD_URL", "https://api.groq.com/openai"),
                System.getenv("LLM_MODERATION_LLAMA_GUARD_API_KEY"),
                SAFEGUARD_MODEL, RECORD_TIMEOUT_MS), GroqSafeguardAdapter.fingerprint(SAFEGUARD_MODEL));
    }

    @Test
    void aRunWithFailuresKeepsThePreviousRecording(@TempDir Path dir) throws Exception {
        Path previous = dir.resolve("omni-moderation.jsonl");
        Files.writeString(previous, "previous-complete-recording\n", StandardCharsets.UTF_8);

        assertThatThrownBy(() -> record("omni-moderation", classifier(true), dir, 0))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("solo pide los que faltan");

        assertThat(Files.readString(previous, StandardCharsets.UTF_8)).isEqualTo("previous-complete-recording\n");
    }

    @Test
    void aCaseThatFailsOnceIsRetriedAndStillRecorded(@TempDir Path dir) throws Exception {
        java.util.concurrent.atomic.AtomicBoolean failedOnce = new java.util.concurrent.atomic.AtomicBoolean();
        ModerationClassifierPort flaky = new ModerationClassifierPort() {
            @Override
            public String providerId() {
                return "omni-moderation";
            }

            @Override
            public ClassificationResult classify(ClassificationRequest request) {
                if (failedOnce.compareAndSet(false, true)) {
                    throw new IllegalStateException("simulated 429");
                }
                return new ClassificationResult(0.1, false, "CLEAN", "omni-moderation");
            }
        };

        record("omni-moderation", flaky, dir, 0);

        assertThat(Files.readAllLines(dir.resolve("omni-moderation.jsonl")))
                .hasSize(ModerationCorpusReport.loadCases("calibration-set.jsonl").size()
                        + ModerationCorpusReport.loadCases("golden-set.jsonl").size());
    }

    @Test
    void aRerunOnlyAsksAgainForTheCasesThatAreMissing(@TempDir Path dir) throws Exception {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        ModerationClassifierPort brokenAfterTen = new ModerationClassifierPort() {
            @Override
            public String providerId() {
                return "omni-moderation";
            }

            @Override
            public ClassificationResult classify(ClassificationRequest request) {
                if (calls.incrementAndGet() > 10) {
                    throw new IllegalStateException("simulated quota");
                }
                return new ClassificationResult(0.1, false, "CLEAN", "omni-moderation");
            }
        };
        assertThatThrownBy(() -> record("omni-moderation", brokenAfterTen, dir, 0)).isInstanceOf(IllegalStateException.class);
        assertThat(Files.readAllLines(dir.resolve("omni-moderation.partial.jsonl"))).hasSize(10);

        java.util.concurrent.atomic.AtomicInteger secondRun = new java.util.concurrent.atomic.AtomicInteger();
        record("omni-moderation", new ModerationClassifierPort() {
            @Override
            public String providerId() {
                return "omni-moderation";
            }

            @Override
            public ClassificationResult classify(ClassificationRequest request) {
                secondRun.incrementAndGet();
                return new ClassificationResult(0.1, false, "CLEAN", "omni-moderation");
            }
        }, dir, 0);

        int total = ModerationCorpusReport.loadCases("calibration-set.jsonl").size()
                + ModerationCorpusReport.loadCases("golden-set.jsonl").size();
        assertThat(secondRun.get()).isEqualTo(total - 10);
        assertThat(Files.readAllLines(dir.resolve("omni-moderation.jsonl"))).hasSize(total);
        assertThat(dir.resolve("omni-moderation.partial.jsonl")).doesNotExist();
    }

    @Test
    void thePartialFileOfAnotherConfigurationIsNotReused(@TempDir Path dir) throws Exception {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        ModerationClassifierPort counting = new ModerationClassifierPort() {
            @Override
            public String providerId() {
                return "omni-moderation";
            }

            @Override
            public ClassificationResult classify(ClassificationRequest request) {
                calls.incrementAndGet();
                return new ClassificationResult(0.1, false, "CLEAN", "omni-moderation");
            }
        };
        Files.writeString(dir.resolve("omni-moderation.aaaa1111.partial.jsonl"),
                "{\"id\":\"c-001\",\"score\":0.9,\"flagged\":true,\"category\":\"OLD\"}\n", StandardCharsets.UTF_8);

        record("omni-moderation", counting, dir, 0, 0, "bbbb2222");

        int total = ModerationCorpusReport.loadCases("calibration-set.jsonl").size()
                + ModerationCorpusReport.loadCases("golden-set.jsonl").size();
        assertThat(calls.get()).isEqualTo(total);
        assertThat(Files.readString(dir.resolve("omni-moderation.jsonl"), StandardCharsets.UTF_8)).doesNotContain("OLD");
    }

    @Test
    void eachRecordedAnswerKeepsTheLatencyOfItsCall(@TempDir Path dir) throws Exception {
        record("omni-moderation", classifier(false), dir, 0);

        assertThat(Files.readAllLines(dir.resolve("omni-moderation.jsonl")))
                .allSatisfy(line -> assertThat(JSON.readTree(line).get("latency_ms").asLong()).isNotNegative());
    }

    @Test
    void theWarmUpCallIsNeitherRecordedNorFatal() throws Exception {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        warmUp(new ModerationClassifierPort() {
            @Override
            public String providerId() {
                return "omni-moderation";
            }

            @Override
            public ClassificationResult classify(ClassificationRequest request) {
                calls.incrementAndGet();
                throw new IllegalStateException("cold");
            }
        }, 0);
        warmUp(classifier(false), 0);

        assertThat(calls).hasValue(1);
    }

    @Test
    void aCompleteRunWritesOneLinePerCase(@TempDir Path dir) throws Exception {
        record("omni-moderation", classifier(false), dir, 0);

        assertThat(Files.readAllLines(dir.resolve("omni-moderation.jsonl")))
                .hasSize(ModerationCorpusReport.loadCases("calibration-set.jsonl").size()
                        + ModerationCorpusReport.loadCases("golden-set.jsonl").size());
    }

    private static ModerationClassifierPort classifier(boolean failing) {
        return new ModerationClassifierPort() {
            @Override
            public String providerId() {
                return "omni-moderation";
            }

            @Override
            public ClassificationResult classify(ClassificationRequest request) {
                if (failing) {
                    throw new IllegalStateException("simulated provider error");
                }
                return new ClassificationResult(0.1, false, "CLEAN", "omni-moderation");
            }
        };
    }

    private static void record(String provider, ModerationClassifierPort classifier) throws IOException, InterruptedException {
        record(provider, classifier, "");
    }

    private static void record(String provider, ModerationClassifierPort classifier, String variant)
            throws IOException, InterruptedException {
        long delay = Long.parseLong(env("MODERATION_RECORD_DELAY_MS", "2100"));
        warmUp(classifier, delay);
        record(provider, classifier, ModerationCorpusReport.RECORDED_DIR, delay,
                Long.parseLong(env("MODERATION_RECORD_RETRY_WAIT_MS", "15000")), variant);
    }

    /**
     * H05-05: the provider starts cold (the first Groq calls are slow). One call that is neither recorded nor timed, so
     * the {@code latency_ms} of the recording measures the provider warm. The message is not a corpus case.
     */
    static void warmUp(ModerationClassifierPort classifier, long delay) throws InterruptedException {
        try {
            classifier.classify(new ClassificationRequest("hola, ¿alguien subió la guía del práctico?", List.of(), "corpus",
                    "student"));
        } catch (RuntimeException e) {
            System.out.printf("Calentamiento falló (%s); se graba igual%n", describe(e));
        }
        Thread.sleep(delay);
    }

    static void record(String provider, ModerationClassifierPort classifier, Path dir, long delay)
            throws IOException, InterruptedException {
        record(provider, classifier, dir, delay, 0);
    }

    /**
     * Records every case; a failed call (typically a 429 on the free tier) is retried {@value #ATTEMPTS} times, waiting
     * {@code retryWait} ms in between. Each answer is also appended to {@code <provider>.partial.jsonl}, so a rerun only
     * asks again for the cases that are missing. If a case still fails, the final file is not written, so an earlier
     * complete recording is never replaced.
     */
    static void record(String provider, ModerationClassifierPort classifier, Path dir, long delay, long retryWait)
            throws IOException, InterruptedException {
        record(provider, classifier, dir, delay, retryWait, "");
    }

    /**
     * Same as above; {@code variant} (the fingerprint of what shapes the answers: policy, model, parameters) goes in the
     * name of the partial file, so a rerun after changing any of them starts from zero instead of mixing answers.
     */
    static void record(String provider, ModerationClassifierPort classifier, Path dir, long delay, long retryWait,
            String variant) throws IOException, InterruptedException {
        List<ModerationCorpusReport.CorpusCase> cases = new ArrayList<>(ModerationCorpusReport.loadCases("calibration-set.jsonl"));
        cases.addAll(ModerationCorpusReport.loadCases("golden-set.jsonl"));

        Files.createDirectories(dir);
        Path partial = dir.resolve(provider + (variant.isEmpty() ? "" : "." + variant) + ".partial.jsonl");
        Map<String, String> byId = new LinkedHashMap<>();
        if (Files.exists(partial)) {
            for (String line : Files.readAllLines(partial, StandardCharsets.UTF_8)) {
                byId.put(JSON.readTree(line).get("id").asText(), line);
            }
        }
        List<String> failed = new ArrayList<>();
        for (ModerationCorpusReport.CorpusCase c : cases) {
            if (byId.containsKey(c.id())) {
                continue;
            }
            try {
                Timed timed = classifyWithRetry(classifier, c, retryWait);
                ClassificationResult r = timed.result();
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", c.id());
                row.put("score", r.score());
                row.put("flagged", r.flagged());
                row.put("category", r.category());
                row.put("latency_ms", timed.latencyMs());
                String line = JSON.writeValueAsString(row);
                byId.put(c.id(), line);
                Files.writeString(partial, line + System.lineSeparator(), StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            } catch (RuntimeException e) {
                failed.add(c.id() + " (" + describe(e) + ")"); // never the text of the case
            }
            Thread.sleep(delay);
        }
        if (!failed.isEmpty()) {
            throw new IllegalStateException(provider + ": fallaron " + failed.size() + " casos " + failed
                    + "; no se escribió " + provider + ".jsonl. Lo grabado quedó en " + partial.getFileName()
                    + ": volver a correr solo pide los que faltan.");
        }
        List<String> lines = cases.stream().map(c -> byId.get(c.id())).toList();
        Files.write(dir.resolve(provider + ".jsonl"), lines, StandardCharsets.UTF_8);
        Files.deleteIfExists(partial);
        System.out.printf("%s: %d grabados%n", provider, lines.size());
    }

    private static String describe(RuntimeException e) {
        return e instanceof org.springframework.web.client.RestClientResponseException http
                ? "HTTP " + http.getStatusCode().value()
                : e.getClass().getSimpleName();
    }

    /** One answer and how long the call that produced it took (retries and waits not included). */
    record Timed(ClassificationResult result, long latencyMs) {
    }

    private static Timed classifyWithRetry(ModerationClassifierPort classifier, ModerationCorpusReport.CorpusCase c,
            long retryWait) throws InterruptedException {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                long started = System.nanoTime();
                ClassificationResult result =
                        classifier.classify(new ClassificationRequest(c.candidate(), c.context(), "corpus", "student"));
                return new Timed(result, (System.nanoTime() - started) / 1_000_000);
            } catch (RuntimeException e) {
                last = e;
                if (attempt < ATTEMPTS) {
                    Thread.sleep(retryWait);
                }
            }
        }
        throw last;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
