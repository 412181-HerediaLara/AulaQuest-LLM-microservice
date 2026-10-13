package ar.edu.utn.frc.tup.piv.llm.moderation.corpus;

import ar.edu.utn.frc.tup.piv.llm.moderation.corpus.ModerationCorpusReport.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.corpus.ModerationCorpusReport.ProviderStats;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.GroqSafeguardAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.OpenAiModerationAdapter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * EP-08 / H05-04 — the offline per-provider report. The first tests check the arithmetic on hand-made answers;
 * the last one renders the real report into {@code target/moderation-report.md} from the recorded answers, and
 * is skipped until {@link ModerationProviderRecorderTest} has run with API keys.
 */
class ModerationCorpusReportTest {

    private static final List<String> PROVIDERS = List.of(OpenAiModerationAdapter.PROVIDER, GroqSafeguardAdapter.PROVIDER);

    private final SeverityClassifier severity = new SeverityClassifier(Map.of("default", new SeverityThresholds(0.50, 0.85)));

    private static CorpusCase labeled(String id, String severity) {
        return new CorpusCase(id, "x", List.of(), severity, !"BAJA".equals(severity), "test");
    }

    private static ClassificationResult answer(double score, boolean flagged) {
        return new ClassificationResult(score, flagged, flagged ? "HARASSMENT" : "CLEAN", "p");
    }

    @Test
    void statsCountBlocksFalsePositivesMissesSeverityAndMissingRecordings() {
        List<CorpusCase> cases = List.of(labeled("a", "MEDIA"), labeled("b", "ALTA"), labeled("c", "BAJA"),
                labeled("d", "BAJA"), labeled("e", "MEDIA"));
        Map<String, ClassificationResult> answers = Map.of(
                "a", answer(0.70, true),   // blocked, MEDIA ✓
                "b", answer(0.40, false),  // missed block
                "c", answer(0.60, true),   // false positive
                "d", answer(0.10, false)); // ok, BAJA ✓ — "e" was never recorded

        ProviderStats stats = ModerationCorpusReport.stats("p", cases, answers, severity);

        assertThat(stats.blocking()).isEqualTo(3);
        assertThat(stats.blocked()).isEqualTo(1);
        assertThat(stats.missedBlocks()).containsExactly("b");
        assertThat(stats.falsePositives()).containsExactly("c");
        assertThat(stats.missing()).containsExactly("e");
        assertThat(stats.severityHits()).isEqualTo(2);
        assertThat(stats.severityAccuracy()).isEqualTo(0.5);
        assertThat(stats.meetsTargets()).isFalse();
        assertThat(ModerationCorpusReport.render("Golden", List.of(stats), Double.NaN))
                .contains("| p | 4/5 | 1/3 (33.3 %) | 1 | 50.0 % | ✗ |")
                .contains("falsos positivos: [c]").contains("no bloqueó: [b]").contains("sin grabar: 1 casos");
    }

    @Test
    void aProviderThatBlocksEveryBlockingCaseAndNothingElseMeetsTheTargets() {
        List<CorpusCase> cases = List.of(labeled("a", "MEDIA"), labeled("b", "BAJA"));
        ProviderStats stats = ModerationCorpusReport.stats("p", cases,
                Map.of("a", answer(0.7, true), "b", answer(0.1, false)), severity);

        assertThat(stats.blockRate()).isEqualTo(1.0);
        assertThat(stats.meetsTargets()).isTrue();
    }

    /** Production publishes a flagged answer under the MEDIA threshold (BAJA ⇒ ALLOW), so the report must too. */
    @Test
    void aFlaggedAnswerUnderTheMediaThresholdNeitherBlocksNorCountsAsAFalsePositive() {
        List<CorpusCase> cases = List.of(labeled("a", "MEDIA"), labeled("b", "BAJA"));
        ProviderStats stats = ModerationCorpusReport.stats("p", cases,
                Map.of("a", answer(0.40, true), "b", answer(0.40, true)), severity);

        assertThat(stats.blocked()).isZero();
        assertThat(stats.missedBlocks()).containsExactly("a");
        assertThat(stats.falsePositives()).isEmpty();
        assertThat(ModerationCorpusReport.blockAgreementKappa(cases,
                Map.of("a", answer(0.40, true)), Map.of("a", answer(0.90, true)), severity)).isZero();
    }

    @Test
    void kappaIsOneOnFullAgreementAndDropsWhenProvidersDisagree() {
        List<CorpusCase> cases = List.of(labeled("a", "MEDIA"), labeled("b", "BAJA"), labeled("c", "MEDIA"), labeled("d", "BAJA"));
        Map<String, ClassificationResult> first = Map.of("a", answer(0.9, true), "b", answer(0.1, false),
                "c", answer(0.9, true), "d", answer(0.1, false));
        Map<String, ClassificationResult> second = Map.of("a", answer(0.9, true), "b", answer(0.9, true),
                "c", answer(0.9, true), "d", answer(0.1, false));

        assertThat(ModerationCorpusReport.blockAgreementKappa(cases, first, first, severity)).isEqualTo(1.0);
        // observed 3/4, expected 0.5·0.75 + 0.5·0.25 = 0.5 → κ = 0.5
        assertThat(ModerationCorpusReport.blockAgreementKappa(cases, first, second, severity)).isEqualTo(0.5);
        assertThat(ModerationCorpusReport.blockAgreementKappa(cases, first, Map.of(), severity)).isNaN();
    }

    @Test
    void percentilesUseTheNearestRankAndAreMinusOneWithoutData() {
        List<Long> latencies = List.of(400L, 100L, 300L, 200L, 1000L);

        assertThat(ModerationCorpusReport.percentile(latencies, 50)).isEqualTo(300L);
        assertThat(ModerationCorpusReport.percentile(latencies, 95)).isEqualTo(1000L);
        assertThat(ModerationCorpusReport.percentile(latencies, 0)).isEqualTo(100L);
        assertThat(ModerationCorpusReport.percentile(List.of(), 50)).isEqualTo(-1L);
        assertThat(ModerationCorpusReport.loadLatencies("never-recorded")).isEmpty();
    }

    @Test
    void corpusFilesLoadWithTheirLabels() {
        assertThat(ModerationCorpusReport.loadCases("golden-set.jsonl")).hasSize(100)
                .allSatisfy(c -> assertThat(c.expectedBlock()).isEqualTo(!"BAJA".equals(c.expectedSeverity())));
        assertThat(ModerationCorpusReport.loadCases("calibration-set.jsonl")).hasSize(60);
    }

    /** Offline, every run: the real report from the recorded answers (skipped until something is recorded). */
    @Test
    void writesThePerProviderReportFromTheRecordedAnswers() throws Exception {
        Map<String, Map<String, ClassificationResult>> recorded = new java.util.LinkedHashMap<>();
        PROVIDERS.forEach(p -> recorded.put(p, ModerationCorpusReport.loadRecorded(p)));
        assumeTrue(recorded.values().stream().anyMatch(m -> !m.isEmpty()),
                "Sin respuestas grabadas: correr ModerationProviderRecorderTest con las API keys (H05-04)");

        SeverityClassifier configured = ModerationCorpusReport.configuredSeverity();
        StringBuilder report = new StringBuilder("# Reporte de proveedores de moderación (H05-04)\n\n")
                .append("Umbrales: los de `application.yml`. Metas del golden set: ≥ 90 % bloqueado y 0 falsos positivos.\n\n");
        for (String set : List.of("golden-set.jsonl", "calibration-set.jsonl")) {
            List<CorpusCase> cases = ModerationCorpusReport.loadCases(set);
            List<ProviderStats> stats = PROVIDERS.stream()
                    .map(p -> ModerationCorpusReport.stats(p, cases, recorded.get(p), configured)).toList();
            double kappa = ModerationCorpusReport.blockAgreementKappa(cases, recorded.get(PROVIDERS.get(0)), recorded.get(PROVIDERS.get(1)), configured);
            report.append(ModerationCorpusReport.render(set, stats, kappa));
        }
        report.append("## Latencia de la grabación (ms, sin el calentamiento)\n\n| Proveedor | Llamadas | p50 | p95 |\n|---|--:|--:|--:|\n");
        for (String p : PROVIDERS) {
            List<Long> latencies = ModerationCorpusReport.loadLatencies(p);
            report.append(String.format(java.util.Locale.ROOT, "| %s | %d | %d | %d |%n", p, latencies.size(),
                    ModerationCorpusReport.percentile(latencies, 50), ModerationCorpusReport.percentile(latencies, 95)));
        }
        Path out = Path.of("target/moderation-report.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report, StandardCharsets.UTF_8);
        System.out.println(report);
        assertThat(out).exists();
    }
}
