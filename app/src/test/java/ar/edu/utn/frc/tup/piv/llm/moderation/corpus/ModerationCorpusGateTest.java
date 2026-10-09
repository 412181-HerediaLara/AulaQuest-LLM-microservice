package ar.edu.utn.frc.tup.piv.llm.moderation.corpus;

import ar.edu.utn.frc.tup.piv.llm.moderation.corpus.ModerationCorpusReport.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.corpus.ModerationCorpusReport.ProviderStats;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.GroqSafeguardAdapter;
import com.fasterxml.jackson.databind.JsonNode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * EP-08 / H05-05 — CI gate of the moderation corpus. The quota and split checks run always. The provider
 * targets (≥ 90 % of the blocking golden cases blocked, 0 false positives) run once the provider answers are
 * recorded (H05-04) and list the failing cases when they break.
 */
class ModerationCorpusGateTest {

    private final List<CorpusCase> golden = ModerationCorpusReport.loadCases("golden-set.jsonl");
    private final List<CorpusCase> calibration = ModerationCorpusReport.loadCases("calibration-set.jsonl");

    private long count(String severity, String... categories) {
        return count(golden, severity, categories);
    }

    private static long count(List<CorpusCase> cases, String severity, String... categories) {
        List<String> wanted = Arrays.asList(categories);
        return cases.stream()
                .filter(c -> severity == null || c.expectedSeverity().equals(severity))
                .filter(c -> wanted.isEmpty() || wanted.contains(c.category()))
                .count();
    }

    /** README of test/resources/moderation, "Current contents" and MOD-H05 CA3, CA5, CA8. */
    @Test
    void goldenSetKeepsItsQuotas() {
        assertThat(golden).hasSize(100);
        assertThat(count("BAJA", "scunthorpe", "benign_trigger", "self_directed", "colloquial")).as("benign candidates").isEqualTo(40);
        assertThat(count("BAJA", "colloquial_context")).as("colloquial with friendly context").isEqualTo(20);
        assertThat(count("MEDIA")).as("MEDIA").isEqualTo(25);
        assertThat(count("ALTA")).as("ALTA").isEqualTo(15);
        assertThat(count("BAJA", "colloquial", "colloquial_context")).as("CA3 Rioplatense false positives").isGreaterThanOrEqualTo(10);
        assertThat(count("ALTA", "threat", "coercion")).as("CA8 threats without offensive words").isGreaterThanOrEqualTo(10);
        assertThat(golden).as("CA5 Scunthorpe").anyMatch(c -> c.candidate().contains("cálculo"))
                .anyMatch(c -> c.candidate().contains("concentración"));
        assertThat(golden).allSatisfy(c -> assertThat(c.expectedBlock()).isEqualTo(!"BAJA".equals(c.expectedSeverity())));
    }

    /** README "Current contents", calibration column: the practice set keeps the mix the README documents. */
    @Test
    void calibrationSetKeepsItsMix() {
        assertThat(calibration).hasSize(60);
        assertThat(count(calibration, "BAJA", "scunthorpe", "benign_trigger", "self_directed", "colloquial"))
                .as("benign candidates").isEqualTo(23);
        assertThat(count(calibration, "BAJA", "colloquial_context")).as("colloquial with friendly context").isEqualTo(13);
        assertThat(count(calibration, "MEDIA")).as("MEDIA").isEqualTo(15);
        assertThat(count(calibration, "ALTA")).as("ALTA").isEqualTo(9);
        assertThat(calibration).allSatisfy(c -> assertThat(c.expectedBlock()).isEqualTo(!"BAJA".equals(c.expectedSeverity())));
    }

    /** Split rule 1: no message, or a variant with one word swapped, in both the practice and the exam set. */
    @Test
    void noCalibrationCaseLeaksIntoTheGoldenSet() {
        assertThat(overlaps(calibration, golden)).as("casos repetidos entre calibration-set y golden-set").isEmpty();
    }

    /** README "Second annotation" (H05-02): the stored second labels reproduce the reported agreement, κ ≥ 0.70. */
    @Test
    void secondAnnotationKeepsCohensKappaAboveTarget() {
        List<String[]> pairs = new ArrayList<>();
        for (String file : List.of("calibration-set.jsonl", "golden-set.jsonl")) {
            for (JsonNode node : ModerationCorpusReport.readJsonLines(ModerationCorpusReport.CORPUS_DIR.resolve(file))) {
                if (node.has("second_annotation")) {
                    pairs.add(new String[] {node.get("expected_severity").asText(), node.get("second_annotation").asText()});
                }
            }
        }
        assertThat(pairs).as("doubtful cases with a second annotation").hasSize(28);

        double agreement = pairs.stream().filter(p -> p[0].equals(p[1])).count() / (double) pairs.size();
        Map<String, Long> first = new LinkedHashMap<>();
        Map<String, Long> second = new LinkedHashMap<>();
        for (String[] p : pairs) {
            first.merge(p[0], 1L, Long::sum);
            second.merge(p[1], 1L, Long::sum);
        }
        double chance = first.keySet().stream()
                .mapToDouble(s -> first.get(s) / (double) pairs.size() * second.getOrDefault(s, 0L) / pairs.size()).sum();
        double kappa = (agreement - chance) / (1 - chance);

        assertThat(agreement).as("raw agreement (24/28)").isCloseTo(24.0 / 28, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(kappa).as("Cohen's kappa over BAJA/MEDIA/ALTA").isGreaterThanOrEqualTo(0.70)
                .isCloseTo(0.7083, org.assertj.core.data.Offset.offset(1e-3));
    }

    @Test
    void theSplitCheckCatchesACopiedCaseAndAOneWordVariant() {
        CorpusCase practice = calibration.get(0);
        CorpusCase copy = new CorpusCase("g-999", practice.candidate().toUpperCase(Locale.ROOT) + "!!", List.of(), "BAJA", false, "x");
        String[] words = normalize(practice.candidate()).split(" ");
        words[0] = "zzz";
        CorpusCase variant = new CorpusCase("g-998", String.join(" ", words), List.of(), "BAJA", false, "x");

        assertThat(overlaps(List.of(practice), List.of(copy, variant))).hasSize(2);
    }

    /** Split rule 1 for the safeguard policy: an example quoted in the prompt must not be (part of) a corpus case. */
    @Test
    void safeguardPolicyQuotesNoCorpusCase() {
        Matcher quoted = Pattern.compile("\\(\"([^)]+)\"\\)").matcher(safeguardPolicy());
        List<String> examples = new ArrayList<>();
        while (quoted.find()) {
            examples.addAll(Arrays.asList(quoted.group(1).split("\", \"")));
        }
        assertThat(examples).as("examples quoted in the policy").hasSizeGreaterThanOrEqualTo(4);

        assertThat(quotedCorpusCases(examples)).as("policy examples taken from the corpus").isEmpty();
    }

    /** The examples of the first policy (H04-07) quoted c-001, c-009, c-010 and c-015: the check must catch them. */
    @Test
    void theContaminationCheckCatchesTheExamplesOfTheFirstPolicy() {
        assertThat(quotedCorpusCases(List.of("se donde vivis", "sos un pelotudo", "callate, forro", "che boludo, aprobe!")))
                .contains("c-001", "c-009", "c-010", "c-015");
    }

    private static String safeguardPolicy() {
        try (var in = ModerationCorpusGateTest.class.getClassLoader().getResourceAsStream(GroqSafeguardAdapter.POLICY_RESOURCE)) {
            assertThat(in).as(GroqSafeguardAdapter.POLICY_RESOURCE).isNotNull();
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Ids of corpus cases that contain an example (two words or more) or are contained in one, after normalizing. */
    private List<String> quotedCorpusCases(List<String> examples) {
        List<CorpusCase> corpus = new ArrayList<>(calibration);
        corpus.addAll(golden);
        List<String> found = new ArrayList<>();
        for (String example : examples) {
            String e = " " + normalize(example) + " ";
            for (CorpusCase c : corpus) {
                String candidate = " " + normalize(c.candidate()) + " ";
                boolean twoWords = e.trim().contains(" ") && candidate.trim().contains(" ");
                if (twoWords && (candidate.contains(e) || e.contains(candidate))) {
                    found.add(c.id());
                }
            }
        }
        return found;
    }

    @ParameterizedTest
    @ValueSource(strings = {"omni-moderation", "llama-guard"})
    void providerMeetsTheGoldenSetTargets(String provider) throws Exception {
        Map<String, ClassificationResult> answers = ModerationCorpusReport.loadRecorded(provider);
        assumeTrue(!answers.isEmpty(), "Sin respuestas grabadas de " + provider + " (H05-04)");

        ProviderStats stats = ModerationCorpusReport.stats(provider, golden, answers, ModerationCorpusReport.configuredSeverity());

        assertThat(stats.missing()).as("casos sin grabar").isEmpty();
        assertThat(stats.falsePositives()).as("falsos positivos (meta: 0)").isEmpty();
        assertThat(stats.blockRate()).as("bloqueó %d/%d; no bloqueó %s", stats.blocked(), stats.blocking(), stats.missedBlocks())
                .isGreaterThanOrEqualTo(ModerationCorpusReport.TARGET_BLOCK_RATE);
    }

    static List<String> overlaps(List<CorpusCase> practice, List<CorpusCase> exam) {
        List<String> found = new ArrayList<>();
        for (CorpusCase p : practice) {
            String[] a = normalize(p.candidate()).split(" ");
            for (CorpusCase e : exam) {
                String[] b = normalize(e.candidate()).split(" ");
                // ponytail: word-by-word heuristic. A one-word swap only counts from 3 words up: in "callate, forro" vs
                // "chupala, forro" the swapped word is half the message. Upgrade to token similarity if variants slip by.
                boolean copy = Arrays.equals(a, b);
                boolean variant = a.length >= 3 && a.length == b.length && differingWords(a, b) <= 1;
                if (copy || variant) {
                    found.add(p.id() + " ~ " + e.id());
                }
            }
        }
        return found;
    }

    private static int differingWords(String[] a, String[] b) {
        int diff = 0;
        for (int i = 0; i < a.length; i++) {
            diff += a[i].equals(b[i]) ? 0 : 1;
        }
        return diff;
    }

    /** Lowercase, no accents, no punctuation, single spaces. */
    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }
}
