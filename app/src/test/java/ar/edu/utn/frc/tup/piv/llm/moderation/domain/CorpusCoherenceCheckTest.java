package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCoherence.Finding;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** MOD-H12 / H12-T04: el chequeo que decide si una política se puede activar. */
class CorpusCoherenceCheckTest {

  private static final ModerationSeverity MEDIA = ModerationSeverity.MEDIA;
  private static final ModerationSeverity ALTA = ModerationSeverity.ALTA;

  private static CorpusCase caseOf(
      CorpusDataset dataset, String ref, String text, String category, ModerationSeverity severity) {
    return new CorpusCase(null, ref, dataset, text, List.of(),
        new CorpusCase.Label(category, severity, severity != ModerationSeverity.BAJA, false, null, null));
  }

  private static CorpusCase practice(String ref, String text, String category, ModerationSeverity s) {
    return caseOf(CorpusDataset.CALIBRATION, ref, text, category, s);
  }

  private static CorpusCase exam(String ref, String text, String category, ModerationSeverity s) {
    return caseOf(CorpusDataset.GOLDEN, ref, text, category, s);
  }

  private static CorpusCoherence check(
      List<CorpusCase> calibration, List<CorpusCase> golden, boolean first) {
    return CorpusCoherenceCheck.check(CorpusPolicy.derive(calibration), calibration, golden, first);
  }

  private static List<String> rules(List<Finding> findings) {
    return findings.stream().map(Finding::rule).toList();
  }

  /** Corpus mínimo y sano: cada protegida con 3 y 3 casos. */
  private static List<CorpusCase> healthyPractice() {
    List<CorpusCase> list = new ArrayList<>();
    for (String category : List.of("threat", "threat_insult", "coercion", "hate")) {
      for (int i = 1; i <= 3; i++) {
        list.add(practice("c-" + category + i, "practica " + category + " numero " + i, category, ALTA));
      }
    }
    return list;
  }

  private static List<CorpusCase> healthyExam() {
    List<CorpusCase> list = new ArrayList<>();
    for (String category : List.of("threat", "threat_insult", "coercion", "hate")) {
      for (int i = 1; i <= 3; i++) {
        list.add(exam("g-" + category + i, "examen " + category + " otro " + i + " texto distinto", category, ALTA));
      }
    }
    return list;
  }

  @Test
  void aCoherentCorpusCanBeActivatedWithoutFindings() {
    CorpusCoherence result = check(healthyPractice(), healthyExam(), false);

    assertThat(result.canActivate()).isTrue();
    assertThat(result.blocking()).isEmpty();
    assertThat(result.warnings()).isEmpty();
  }

  @Test
  void aGoldenLabelThatContradictsThePolicyBlocksAndNamesTheCase() {
    List<CorpusCase> golden = healthyExam();
    golden.add(exam("g-900", "otro examen cualquiera", "insult", ALTA));
    List<CorpusCase> practice = healthyPractice();
    practice.add(practice("c-900", "una practica cualquiera", "insult", MEDIA));

    CorpusCoherence result = check(practice, golden, false);

    assertThat(result.canActivate()).isFalse();
    assertThat(result.blocking()).singleElement().satisfies(f -> {
      assertThat(f.rule()).isEqualTo("golden_label_mismatch");
      assertThat(f.subject()).isEqualTo("g-900");
    });
  }

  @Test
  void aNonUnanimousCategoryBlocksAndListsTheCasesInConflict() {
    List<CorpusCase> practice = healthyPractice();
    practice.add(practice("c-900", "insulto uno", "insult", MEDIA));
    practice.add(practice("c-901", "insulto dos", "insult", ALTA));

    CorpusCoherence result = check(practice, healthyExam(), false);

    assertThat(result.canActivate()).isFalse();
    assertThat(result.blocking()).singleElement().satisfies(f -> {
      assertThat(f.rule()).isEqualTo("category_not_unanimous");
      assertThat(f.subject()).isEqualTo("insult");
      assertThat(f.detail()).contains("c-900").contains("c-901");
    });
  }

  @Test
  void aMessageInBothSetsBlocksAndNamesBothCases() {
    List<CorpusCase> golden = healthyExam();
    golden.add(exam("g-900", "Te voy a buscar a la salida!", "threat", ALTA));
    List<CorpusCase> practice = healthyPractice();
    practice.add(practice("c-900", "te voy a buscar a la salida", "threat", ALTA));

    CorpusCoherence result = check(practice, golden, false);

    assertThat(result.canActivate()).isFalse();
    assertThat(result.blocking()).singleElement().satisfies(f -> {
      assertThat(f.rule()).isEqualTo("message_in_both_sets");
      assertThat(f.subject()).isEqualTo("g-900");
      assertThat(f.detail()).contains("c-900");
    });
  }

  @Test
  void aOneWordVariantAlsoCountsAsOverlap() {
    List<CorpusCase> golden = healthyExam();
    golden.add(exam("g-900", "te voy a esperar a la salida", "threat", ALTA));
    List<CorpusCase> practice = healthyPractice();
    practice.add(practice("c-900", "te voy a buscar a la salida", "threat", ALTA));

    assertThat(rules(check(practice, golden, false).blocking())).containsExactly("message_in_both_sets");
  }

  @Test
  void aCategoryWithoutGoldenCasesIsOnlyAWarning() {
    List<CorpusCase> practice = healthyPractice();
    practice.add(practice("c-900", "un insulto de practica", "insult", MEDIA));

    CorpusCoherence result = check(practice, healthyExam(), false);

    assertThat(result.canActivate()).isTrue();
    assertThat(result.warnings()).singleElement().satisfies(f -> {
      assertThat(f.rule()).isEqualTo("no_golden_coverage");
      assertThat(f.subject()).isEqualTo("insult");
    });
  }

  @Test
  void goldenCasesOfARemovedCategoryLeaveTheExamAndAreListed() {
    List<CorpusCase> golden = healthyExam();
    golden.add(exam("g-900", "caso de una categoria sin practica", "insult", MEDIA));
    golden.add(exam("g-901", "otro caso de la categoria sin practica", "insult", MEDIA));

    CorpusCoherence result = check(healthyPractice(), golden, false);

    assertThat(result.canActivate()).isTrue();
    assertThat(result.warnings()).singleElement().satisfies(f -> {
      assertThat(f.rule()).isEqualTo("exam_cases_without_policy");
      assertThat(f.subject()).isEqualTo("insult");
      assertThat(f.detail()).contains("g-900").contains("g-901");
    });
  }

  @Test
  void aProtectedCategoryBelowTheMinimumBlocksAfterTheFirstPolicy() {
    List<CorpusCase> golden = healthyExam();
    golden.removeIf(c -> c.caseRef().equals("g-hate3"));

    CorpusCoherence result = check(healthyPractice(), golden, false);

    assertThat(result.canActivate()).isFalse();
    assertThat(result.blocking()).singleElement().satisfies(f -> {
      assertThat(f.rule()).isEqualTo("protected_below_minimum");
      assertThat(f.subject()).isEqualTo("hate");
      assertThat(f.detail()).contains("golden 2").contains("mínimo 3");
    });
  }

  @Test
  void theFirstPolicyOnlyWarnsAboutAProtectedCategoryBelowTheMinimum() {
    List<CorpusCase> practice = healthyPractice();
    practice.removeIf(c -> c.caseRef().startsWith("c-coercion"));

    CorpusCoherence result = check(practice, healthyExam(), true);

    assertThat(result.canActivate()).isTrue();
    assertThat(result.blocking()).isEmpty();
    assertThat(rules(result.warnings())).contains("protected_below_minimum");
  }

  @Test
  void aProtectedCategoryWithoutAnyGoldenCaseBlocksAfterTheFirstPolicy() {
    List<CorpusCase> golden = healthyExam();
    golden.removeIf(c -> c.label().category().equals("hate"));

    CorpusCoherence result = check(healthyPractice(), golden, false);

    assertThat(result.canActivate()).isFalse();
    assertThat(rules(result.blocking())).containsExactly("protected_below_minimum");
    assertThat(rules(result.warnings())).containsExactly("no_golden_coverage");
  }

  @Test
  void aCaseInTheWrongSetIsRejected() {
    CorpusCase wrong = exam("g-001", "texto", "insult", MEDIA);
    CorpusPolicy policy = CorpusPolicy.derive(List.of());

    assertThatThrownBy(() -> CorpusCoherenceCheck.check(policy, List.of(wrong), List.of(), false))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("g-001");
  }

  @Test
  void theFindingsNeverCarryTheMessageText() {
    List<CorpusCase> golden = healthyExam();
    golden.add(exam("g-900", "texto secreto del examen", "insult", ALTA));
    List<CorpusCase> practice = healthyPractice();
    practice.add(practice("c-900", "texto secreto de practica", "insult", MEDIA));

    CorpusCoherence result = check(practice, golden, false);

    assertThat(result.blocking()).isNotEmpty().noneMatch(f -> f.detail().contains("secreto")
        || f.subject().contains("secreto"));
  }

  /** Cifras de la sección 5 del documento 12-moderacion-golden-coherente.md. */
  @Test
  void theSeededCorpusIsCoherentAndOnlyWarnsAsAFirstPolicy() throws IOException {
    List<CorpusCase> practice = seed("calibration-set.jsonl", CorpusDataset.CALIBRATION);
    List<CorpusCase> golden = seed("golden-set.jsonl", CorpusDataset.GOLDEN);

    CorpusPolicy policy = CorpusPolicy.derive(practice);
    CorpusCoherence first = CorpusCoherenceCheck.check(policy, practice, golden, true);
    CorpusCoherence later = CorpusCoherenceCheck.check(policy, practice, golden, false);

    assertThat(policy.isUnanimous()).isTrue();
    assertThat(policy.severityByCategory()).hasSize(12);
    assertThat(first.canActivate()).isTrue();
    assertThat(first.warnings()).extracting(Finding::subject)
        .containsExactlyInAnyOrder("coercion", "hate", "threat_insult");
    assertThat(later.canActivate()).isFalse();
    assertThat(later.blocking()).extracting(Finding::subject)
        .containsExactlyInAnyOrder("coercion", "hate", "threat_insult");
  }

  private static List<CorpusCase> seed(String file, CorpusDataset dataset) throws IOException {
    ObjectMapper mapper = new ObjectMapper();
    List<CorpusCase> cases = new ArrayList<>();
    try (InputStream in = CorpusCoherenceCheckTest.class.getResourceAsStream("/moderation/" + file)) {
      for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
        if (!line.isBlank()) {
          cases.add(toCase(mapper.readTree(line), dataset));
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return cases;
  }

  private static CorpusCase toCase(JsonNode node, CorpusDataset dataset) {
    ModerationSeverity severity = ModerationSeverity.valueOf(node.get("expected_severity").asText());
    return new CorpusCase(null, node.get("id").asText(), dataset, node.get("candidate").asText(),
        List.of(), new CorpusCase.Label(node.get("category").asText(), severity,
            node.get("expected_block").asBoolean(), node.get("doubtful").asBoolean(), null, null));
  }
}
