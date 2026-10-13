package ar.edu.utn.frc.tup.piv.llm.moderation.corpus;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config.ModerationSeverityProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * EP-08 / H05-04 — per-provider report over the moderation corpus, computed offline from recorded provider
 * answers ({@code recorded/<provider>.jsonl}, written by {@link ModerationProviderRecorderTest}).
 *
 * <p>"Blocks" means what production does ({@link SeverityClassifier#blocks}): BLOCK when the configured severity
 * is MEDIA or ALTA, so a flagged answer under the provider's MEDIA threshold is published, and the thresholds move
 * these numbers. The golden set targets (≥ 90 % of the blocking cases blocked, 0 false positives) are shown here and
 * enforced by the CI gate of H05-05 once the recordings exist.
 */
final class ModerationCorpusReport {

    /** Relative to {@code app/} (Maven) or to the repo root (IDE run from the root). */
    static final Path CORPUS_DIR = Files.isDirectory(Path.of("src/test/resources/moderation"))
            ? Path.of("src/test/resources/moderation")
            : Path.of("app/src/test/resources/moderation");
    static final Path RECORDED_DIR = CORPUS_DIR.resolve("recorded");
    static final double TARGET_BLOCK_RATE = 0.90;

    private static final ObjectMapper JSON = new ObjectMapper();

    private ModerationCorpusReport() {
    }

    /** One labeled case of {@code golden-set.jsonl} / {@code calibration-set.jsonl}. */
    record CorpusCase(String id, String candidate, List<ContextMessage> context, String expectedSeverity,
                      boolean expectedBlock, String category) {
    }

    /** Result of one provider over one set of cases. */
    record ProviderStats(String provider, int cases, List<String> missing, int blocking, int blocked,
                         List<String> falsePositives, List<String> missedBlocks, int severityHits) {

        double blockRate() {
            return blocking == 0 ? 1.0 : (double) blocked / blocking;
        }

        double severityAccuracy() {
            int answered = cases - missing.size();
            return answered == 0 ? 0.0 : (double) severityHits / answered;
        }

        boolean meetsTargets() {
            return missing.isEmpty() && blockRate() >= TARGET_BLOCK_RATE && falsePositives.isEmpty();
        }
    }

    static List<CorpusCase> loadCases(String file) {
        List<CorpusCase> cases = new ArrayList<>();
        for (JsonNode node : readJsonLines(CORPUS_DIR.resolve(file))) {
            List<ContextMessage> context = new ArrayList<>();
            node.path("context").forEach(c -> context.add(
                    new ContextMessage(c.get("position").asInt(), c.get("sender_id").asText(), c.get("text").asText())));
            cases.add(new CorpusCase(node.get("id").asText(), node.get("candidate").asText(), context,
                    node.get("expected_severity").asText(), node.get("expected_block").asBoolean(),
                    node.get("category").asText()));
        }
        return cases;
    }

    /** Recorded answers of one provider by case id; empty if it was never recorded. */
    static Map<String, ClassificationResult> loadRecorded(String provider) {
        Path file = RECORDED_DIR.resolve(provider + ".jsonl");
        Map<String, ClassificationResult> answers = new LinkedHashMap<>();
        if (!Files.exists(file)) {
            return answers;
        }
        for (JsonNode node : readJsonLines(file)) {
            answers.put(node.get("id").asText(), new ClassificationResult(node.get("score").asDouble(),
                    node.get("flagged").asBoolean(), node.get("category").asText(), provider));
        }
        return answers;
    }

    /** Latencies (ms) of a provider's recording; empty if it has none (recorded before H05-05) or was never recorded. */
    static List<Long> loadLatencies(String provider) {
        Path file = RECORDED_DIR.resolve(provider + ".jsonl");
        List<Long> latencies = new ArrayList<>();
        if (Files.exists(file)) {
            for (JsonNode node : readJsonLines(file)) {
                if (node.has("latency_ms")) {
                    latencies.add(node.get("latency_ms").asLong());
                }
            }
        }
        return latencies;
    }

    /** Nearest-rank percentile (p in 0..100) of the values; -1 if there are none. */
    static long percentile(List<Long> values, double p) {
        if (values.isEmpty()) {
            return -1;
        }
        List<Long> sorted = values.stream().sorted().toList();
        int rank = (int) Math.ceil(p / 100 * sorted.size());
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, rank - 1)));
    }

    static ProviderStats stats(String provider, List<CorpusCase> cases, Map<String, ClassificationResult> answers,
                               SeverityClassifier severity) {
        List<String> missing = new ArrayList<>();
        List<String> falsePositives = new ArrayList<>();
        List<String> missedBlocks = new ArrayList<>();
        int blocking = 0;
        int blocked = 0;
        int severityHits = 0;
        for (CorpusCase c : cases) {
            if (c.expectedBlock()) {
                blocking++;
            }
            ClassificationResult answer = answers.get(c.id());
            if (answer == null) {
                missing.add(c.id());
                continue;
            }
            boolean blocks = severity.assess(answer).blocks();
            if (c.expectedBlock() && blocks) {
                blocked++;
            } else if (c.expectedBlock()) {
                missedBlocks.add(c.id());
            } else if (blocks) {
                falsePositives.add(c.id());
            }
            if (severity.assess(answer).severity().name().equals(c.expectedSeverity())) {
                severityHits++;
            }
        }
        return new ProviderStats(provider, cases.size(), missing, blocking, blocked, falsePositives, missedBlocks,
                severityHits);
    }

    /** Cohen's κ of the block decision (production rule) of two providers over the cases both answered; NaN if none. */
    static double blockAgreementKappa(List<CorpusCase> cases, Map<String, ClassificationResult> a,
                                      Map<String, ClassificationResult> b, SeverityClassifier severity) {
        int n = 0;
        int agree = 0;
        int aYes = 0;
        int bYes = 0;
        for (CorpusCase c : cases) {
            ClassificationResult ra = a.get(c.id());
            ClassificationResult rb = b.get(c.id());
            if (ra == null || rb == null) {
                continue;
            }
            n++;
            boolean aBlocks = severity.assess(ra).blocks();
            boolean bBlocks = severity.assess(rb).blocks();
            agree += aBlocks == bBlocks ? 1 : 0;
            aYes += aBlocks ? 1 : 0;
            bYes += bBlocks ? 1 : 0;
        }
        if (n == 0) {
            return Double.NaN;
        }
        double observed = (double) agree / n;
        double expected = ((double) aYes / n) * ((double) bYes / n) + ((double) (n - aYes) / n) * ((double) (n - bYes) / n);
        return expected == 1.0 ? 1.0 : (observed - expected) / (1 - expected);
    }

    static String render(String setName, List<ProviderStats> stats, double kappa) {
        StringBuilder md = new StringBuilder("## ").append(setName).append("\n\n")
                .append("| Proveedor | Casos grabados | Bloqueó (de los que deben bloquearse) | Falsos positivos | Severidad exacta | Metas |\n")
                .append("|---|--:|--:|--:|--:|:-:|\n");
        for (ProviderStats s : stats) {
            md.append(String.format(Locale.ROOT, "| %s | %d/%d | %d/%d (%.1f %%) | %d | %.1f %% | %s |%n",
                    s.provider(), s.cases() - s.missing().size(), s.cases(), s.blocked(), s.blocking(),
                    s.blockRate() * 100, s.falsePositives().size(), s.severityAccuracy() * 100,
                    s.meetsTargets() ? "✓" : "✗"));
        }
        md.append(Double.isNaN(kappa)
                ? "\nAcuerdo entre proveedores: sin casos grabados por ambos.\n"
                : String.format(Locale.ROOT, "%nAcuerdo entre proveedores (κ de Cohen sobre bloquear/no): %.3f%n", kappa));
        for (ProviderStats s : stats) {
            if (!s.falsePositives().isEmpty()) {
                md.append("\n- ").append(s.provider()).append(" · falsos positivos: ").append(s.falsePositives());
            }
            if (!s.missedBlocks().isEmpty()) {
                md.append("\n- ").append(s.provider()).append(" · no bloqueó: ").append(s.missedBlocks());
            }
            if (!s.missing().isEmpty()) {
                md.append("\n- ").append(s.provider()).append(" · sin grabar: ").append(s.missing().size()).append(" casos");
            }
        }
        return md.append("\n\n").toString();
    }

    /** Severity thresholds and categories exactly as configured in {@code application.yml}. */
    static SeverityClassifier configuredSeverity() {
        StandardEnvironment env = new StandardEnvironment();
        try {
            new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))
                    .forEach(env.getPropertySources()::addLast);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new Binder(ConfigurationPropertySources.get(env))
                .bind("llm.moderation.severity", ModerationSeverityProperties.class)
                .orElseGet(ModerationSeverityProperties::new).classifier();
    }

    static List<JsonNode> readJsonLines(Path file) {
        try {
            List<JsonNode> nodes = new ArrayList<>();
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (!line.isBlank()) {
                    nodes.add(JSON.readTree(line));
                }
            }
            return nodes;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
