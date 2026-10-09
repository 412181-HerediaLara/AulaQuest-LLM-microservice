package ar.edu.utn.frc.tup.piv.llm.moderation.corpus;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContentHash;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.GroqSafeguardAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.OpenAiModerationAdapter;
import com.fasterxml.jackson.databind.JsonNode;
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
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * EP-08 — turns the recorded answers of each provider ({@code recorded/<provider>.jsonl}, local, with the case ids)
 * into the versioned replay files {@code src/main/resources/moderation/replay/<provider>.jsonl}, keyed by the SHA-256 of
 * the candidate and without text nor latency, that the {@code moderacion-fake} profile answers with. <b>Runs only when
 * {@code MODERATION_REPLAY_GENERATE=true}</b>:
 *
 * <pre>
 * MODERATION_REPLAY_GENERATE=true ./mvnw -pl app test -Dtest=ModerationReplayGeneratorTest -Djacoco.skip=true
 * </pre>
 *
 * Run it again after recalibrating or recording the corpus; {@link ModerationReplayDataTest} fails when they drift.
 */
class ModerationReplayGeneratorTest {

    static final Path REPLAY_DIR = ModerationCorpusReport.CORPUS_DIR.resolve("../../../main/resources/moderation/replay")
            .normalize();
    static final List<String> PROVIDERS = List.of(GroqSafeguardAdapter.PROVIDER, OpenAiModerationAdapter.PROVIDER);

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    @EnabledIfEnvironmentVariable(named = "MODERATION_REPLAY_GENERATE", matches = "true")
    void generate() throws IOException {
        Files.createDirectories(REPLAY_DIR);
        for (String provider : PROVIDERS) {
            List<String> lines = render(allCases(), ModerationCorpusReport.loadRecorded(provider));
            // LF on every OS, so the files are the same wherever they are generated
            Files.writeString(REPLAY_DIR.resolve(provider + ".jsonl"), String.join("\n", lines) + "\n",
                    StandardCharsets.UTF_8);
            System.out.printf("%s: %d respuestas%n", provider, lines.size());
        }
    }

    @Test
    void eachLineKeepsTheHashAndTheAnswerAndNeverTheTextNorTheLatency() throws IOException {
        List<ModerationCorpusReport.CorpusCase> cases = List.of(case_("c-001", "sos un pelotudo"));
        Map<String, ClassificationResult> answers = Map.of("c-001",
                new ClassificationResult(0.75, true, "INSULT", "llama-guard"));

        List<String> lines = render(cases, answers);

        assertThat(lines).hasSize(1);
        JsonNode row = JSON.readTree(lines.get(0));
        assertThat(row.get("hash").asText()).isEqualTo(ContentHash.sha256("sos un pelotudo"));
        assertThat(row.get("score").asDouble()).isEqualTo(0.75);
        assertThat(row.get("flagged").asBoolean()).isTrue();
        assertThat(row.get("category").asText()).isEqualTo("INSULT");
        assertThat(row.fieldNames()).toIterable().containsExactly("hash", "score", "flagged", "category");
        assertThat(lines.get(0)).doesNotContain("pelotudo").doesNotContain("latency").doesNotContain("c-001");
    }

    @Test
    void aCaseWithoutARecordedAnswerStopsTheGeneration() {
        List<ModerationCorpusReport.CorpusCase> cases = List.of(case_("c-001", "hola"), case_("c-002", "chau"));
        Map<String, ClassificationResult> answers = Map.of("c-001", ClassificationResult.allow("llama-guard"));

        assertThatThrownBy(() -> render(cases, answers))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("c-002")
                .hasMessageNotContaining("chau");
    }

    /** One line per case in corpus order; fails if a case was never recorded, so a partial file is never written. */
    static List<String> render(List<ModerationCorpusReport.CorpusCase> cases, Map<String, ClassificationResult> answers)
            throws IOException {
        List<String> lines = new ArrayList<>();
        for (ModerationCorpusReport.CorpusCase c : cases) {
            ClassificationResult answer = answers.get(c.id());
            if (answer == null) {
                throw new IllegalStateException("Sin respuesta grabada del caso " + c.id()
                        + ": grabar el corpus completo antes de generar");
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("hash", ContentHash.sha256(c.candidate()));
            row.put("score", answer.score());
            row.put("flagged", answer.flagged());
            row.put("category", answer.category());
            lines.add(JSON.writeValueAsString(row));
        }
        return lines;
    }

    /** Calibration then golden, the same order the recorder writes. */
    static List<ModerationCorpusReport.CorpusCase> allCases() {
        List<ModerationCorpusReport.CorpusCase> cases = new ArrayList<>(
                ModerationCorpusReport.loadCases("calibration-set.jsonl"));
        cases.addAll(ModerationCorpusReport.loadCases("golden-set.jsonl"));
        return cases;
    }

    private static ModerationCorpusReport.CorpusCase case_(String id, String candidate) {
        return new ModerationCorpusReport.CorpusCase(id, candidate, List.of(), "BAJA", false, "benign_trigger");
    }
}
