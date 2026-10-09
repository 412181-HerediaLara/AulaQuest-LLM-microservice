package ar.edu.utn.frc.tup.piv.llm.moderation.corpus;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationSeverityCalibrationService;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityCalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityCalibrationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityCalibrationRow;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * EP-08 / H05-05 — guardian of the moderation severity calibration (not the evaluator's course calibration). For
 * every provider with a recording it runs {@link ModerationSeverityCalibrationService} over the calibration set only
 * (never the golden set), writes the table to {@code target/moderation-calibration-<provider>.md} and fails when
 * {@code application.yml} does not hold what the calibrator recommends. Skipped while a provider has no recording.
 */
class ModerationSeverityCalibrationGateTest {

    @ParameterizedTest
    @ValueSource(strings = {"omni-moderation", "llama-guard"})
    void configuredSeverityIsTheCalibratedOne(String provider) throws Exception {
        Map<String, ClassificationResult> answers = ModerationCorpusReport.loadRecorded(provider);
        assumeTrue(!answers.isEmpty(), "Sin respuestas grabadas de " + provider + " (H05-04)");

        List<SeverityCalibrationCase> cases = ModerationCorpusReport.loadCases("calibration-set.jsonl").stream()
                .map(c -> new SeverityCalibrationCase(c.id(), ModerationSeverity.valueOf(c.expectedSeverity())))
                .toList();
        ModerationSeverityCalibrationService service =
                new ModerationSeverityCalibrationService(ModerationCorpusReport.configuredSeverity());
        SeverityCalibrationResult result = service.calibrate(provider, cases, answers);

        Path out = Path.of("target/moderation-calibration-" + provider + ".md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, render(result), StandardCharsets.UTF_8);

        assertThat(service.matchesConfiguration(result))
                .as("application.yml (llm.moderation.severity) no tiene lo calibrado para %s. Poner: %s", provider,
                        recommendation(result))
                .isTrue();
    }

    /** Markdown table: only the thresholds where the outcome changes, plus the chosen one. */
    static String render(SeverityCalibrationResult result) {
        StringBuilder md = new StringBuilder("# Calibración de severidad · ").append(result.provider()).append("\n\n")
                .append("Solo calibration-set.jsonl. Regla: 0 falsos positivos; después, el que más bloquea; "
                        + "ante empate, el umbral más bajo.\n\n")
                .append("Recomendado: ").append(recommendation(result)).append("\n\n");
        SeverityCalibrationRow chosen = result.chosen();
        md.append(String.format(Locale.ROOT, "Con eso bloquea %d/%d (%.1f %%) con %d falsos positivos.%n%n",
                chosen.blocked(), chosen.blocking(), chosen.blockRate() * 100, chosen.falsePositives()));
        if (!result.rows().isEmpty()) {
            md.append("| MEDIA | Bloquea | Falsos positivos | Elegido |\n|--:|--:|--:|:-:|\n");
            SeverityCalibrationRow previous = null;
            for (SeverityCalibrationRow row : result.rows()) {
                boolean changes = previous == null || row.blocked() != previous.blocked()
                        || row.falsePositives() != previous.falsePositives();
                if (changes || row.equals(chosen)) {
                    md.append(String.format(Locale.ROOT, "| %.2f | %d/%d | %d | %s |%n", row.media(), row.blocked(),
                            row.blocking(), row.falsePositives(), row.equals(chosen) ? "✓" : ""));
                }
                previous = row;
            }
        }
        return md.toString();
    }

    static String recommendation(SeverityCalibrationResult result) {
        if (result.byCategory()) {
            return "categories." + result.provider() + " = " + new TreeMap<>(result.categories());
        }
        return String.format(Locale.ROOT, "providers.%s.media = %.2f, alta = %.2f", result.provider(),
                result.thresholds().media(), result.thresholds().alta());
    }
}
