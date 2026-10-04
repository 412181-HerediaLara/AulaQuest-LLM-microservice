package ar.edu.utn.frc.tup.piv.llm.moderation.corpus;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.GroqLlamaGuardAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.OpenAiModerationAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * EP-08 / H05-04 — records the real answers of omni and Llama Guard for every corpus case (golden + calibration)
 * into {@code src/test/resources/moderation/recorded/<provider>.jsonl}, so the report and the CI gate run
 * offline afterwards. <b>Runs only when the provider key is set</b>; otherwise it is skipped. The cases are
 * synthetic, so no student data leaves the service (D-6). The key never reaches a file or a log.
 *
 * <pre>
 * LLM_MODERATION_OMNI_API_KEY=... LLM_MODERATION_LLAMA_GUARD_API_KEY=... \
 *   ./mvnw -pl app test -Dtest=ModerationProviderRecorderTest -Djacoco.skip=true
 * </pre>
 *
 * Optional: {@code LLM_MODERATION_LLAMA_GUARD_MODEL} (confirm the id in the Groq console first) and
 * {@code MODERATION_RECORD_DELAY_MS} (pause between calls, default 2100 ms for Groq's free tier of 30 per minute).
 */
class ModerationProviderRecorderTest {

    private static final int RECORD_TIMEOUT_MS = 15_000; // recording measures answers, not latency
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
    void recordLlamaGuard() throws Exception {
        record(GroqLlamaGuardAdapter.PROVIDER, new GroqLlamaGuardAdapter(
                env("LLM_MODERATION_LLAMA_GUARD_URL", "https://api.groq.com/openai"),
                System.getenv("LLM_MODERATION_LLAMA_GUARD_API_KEY"),
                env("LLM_MODERATION_LLAMA_GUARD_MODEL", "meta-llama/llama-guard-4-12b"), RECORD_TIMEOUT_MS));
    }

    private static void record(String provider, ModerationClassifierPort classifier) throws IOException, InterruptedException {
        long delay = Long.parseLong(env("MODERATION_RECORD_DELAY_MS", "2100"));
        List<ModerationCorpusReport.CorpusCase> cases = new ArrayList<>(ModerationCorpusReport.loadCases("calibration-set.jsonl"));
        cases.addAll(ModerationCorpusReport.loadCases("golden-set.jsonl"));

        List<String> lines = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (ModerationCorpusReport.CorpusCase c : cases) {
            try {
                ClassificationResult r = classifier.classify(new ClassificationRequest(c.candidate(), c.context(), "corpus", "student"));
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", c.id());
                row.put("score", r.score());
                row.put("flagged", r.flagged());
                row.put("category", r.category());
                lines.add(JSON.writeValueAsString(row));
            } catch (RuntimeException e) {
                failed.add(c.id()); // shows up as "sin grabar" in the report; rerun to fill it
            }
            Thread.sleep(delay);
        }
        Files.createDirectories(ModerationCorpusReport.RECORDED_DIR);
        Files.write(ModerationCorpusReport.RECORDED_DIR.resolve(provider + ".jsonl"), lines, StandardCharsets.UTF_8);
        System.out.printf("%s: %d grabados, %d fallaron %s%n", provider, lines.size(), failed.size(), failed);
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
