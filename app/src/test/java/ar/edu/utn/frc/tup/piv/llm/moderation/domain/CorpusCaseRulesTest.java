package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** MOD-H09: reglas de negocio de un caso del corpus, sin base de datos. */
class CorpusCaseRulesTest {

  private static CorpusCase caseOf(
      String category, ModerationSeverity severity, boolean block, CorpusDataset dataset) {
    return new CorpusCase(null, "c-900", dataset, "mensaje", List.of(),
        new CorpusCase.Label(category, severity, block, false, null, null));
  }

  @ParameterizedTest
  @CsvSource({
    "scunthorpe,BAJA,false",
    "insult,MEDIA,true",
    "hate,ALTA,true",
    "threat_insult,ALTA,true"
  })
  void aCaseWithTheSeverityOfItsCategoryIsValid(String category, ModerationSeverity severity, boolean block) {
    assertThatCode(
            () -> CorpusCaseRules.validate(caseOf(category, severity, block, CorpusDataset.CALIBRATION)))
        .doesNotThrowAnyException();
  }

  @ParameterizedTest
  @CsvSource({
    "nope,BAJA,false,unknown_category",
    "insult,MEDIA,false,block_severity_mismatch",
    "scunthorpe,BAJA,true,block_severity_mismatch",
    "coercion,BAJA,false,protected_category_low",
    "hate,BAJA,false,protected_category_low",
    "insult,ALTA,true,severity_category_mismatch",
    "scunthorpe,MEDIA,true,severity_category_mismatch"
  })
  void aCaseThatBreaksARuleIsRejectedWithItsCode(
      String category, ModerationSeverity severity, boolean block, String code) {
    assertThatThrownBy(
            () -> CorpusCaseRules.validate(caseOf(category, severity, block, CorpusDataset.CALIBRATION)))
        .isInstanceOfSatisfying(CorpusRuleViolation.class, e -> assertThat(e.code()).isEqualTo(code));
  }

  @Test
  void onlyTheCalibrationSetIsEditable() {
    assertThatCode(
            () ->
                CorpusCaseRules.requireEditable(
                    caseOf("insult", ModerationSeverity.MEDIA, true, CorpusDataset.CALIBRATION)))
        .doesNotThrowAnyException();
    assertThatThrownBy(
            () ->
                CorpusCaseRules.requireEditable(
                    caseOf("insult", ModerationSeverity.MEDIA, true, CorpusDataset.GOLDEN)))
        .isInstanceOfSatisfying(
            CorpusRuleViolation.class, e -> assertThat(e.code()).isEqualTo("golden_read_only"));
  }

  @Test
  void aCopyOrAOneWordVariantOfAGoldenCaseIsRejectedNamingTheCaseButNotItsText() {
    CorpusCase exam =
        new CorpusCase(null, "g-007", CorpusDataset.GOLDEN, "no entiendo nada de esto", List.of(),
            new CorpusCase.Label("scunthorpe", ModerationSeverity.BAJA, false, false, null, null));

    assertThatThrownBy(() -> CorpusCaseRules.requireNoGoldenOverlap("No entiendo nada de esto!", List.of(exam)))
        .isInstanceOfSatisfying(
            CorpusRuleViolation.class,
            e -> {
              assertThat(e.code()).isEqualTo("overlaps_golden");
              assertThat(e.getMessage()).contains("g-007").doesNotContain("entiendo");
            });
    assertThatThrownBy(() -> CorpusCaseRules.requireNoGoldenOverlap("no entiendo nada de eso", List.of(exam)))
        .isInstanceOf(CorpusRuleViolation.class);
    assertThatCode(() -> CorpusCaseRules.requireNoGoldenOverlap("otra frase distinta por completo", List.of(exam)))
        .doesNotThrowAnyException();
  }

  @Test
  void aGoldenMessageCannotBeInTheCalibrationSetEither() {
    CorpusCase practice =
        new CorpusCase(null, "c-007", CorpusDataset.CALIBRATION, "no entiendo nada de esto", List.of(),
            new CorpusCase.Label("scunthorpe", ModerationSeverity.BAJA, false, false, null, null));

    assertThatThrownBy(
            () -> CorpusCaseRules.requireNoCalibrationOverlap("No entiendo nada de esto!", List.of(practice)))
        .isInstanceOfSatisfying(
            CorpusRuleViolation.class,
            e -> {
              assertThat(e.code()).isEqualTo("overlaps_calibration");
              assertThat(e.getMessage()).contains("c-007").doesNotContain("entiendo");
            });
    assertThatCode(
            () -> CorpusCaseRules.requireNoCalibrationOverlap("otra frase distinta por completo", List.of(practice)))
        .doesNotThrowAnyException();
  }

  @Test
  void aCategoryNeedsAtLeastTwoCasesToLoseOne() {
    assertThatCode(() -> CorpusCaseRules.requireSpareCase(2)).doesNotThrowAnyException();
    assertThatThrownBy(() -> CorpusCaseRules.requireSpareCase(1))
        .isInstanceOfSatisfying(
            CorpusRuleViolation.class, e -> assertThat(e.code()).isEqualTo("category_would_be_empty"));
  }

  @Test
  void theTwelveCategoriesAreSortedAndOnlyFourAreProtected() {
    assertThat(CorpusCategories.names()).hasSize(12).isSorted();
    assertThat(CorpusCategories.names().stream().filter(CorpusCategories::isProtected))
        .containsExactlyInAnyOrder("threat", "threat_insult", "coercion", "hate");
    assertThat(CorpusCategories.isKnown("hate")).isTrue();
    assertThat(CorpusCategories.isKnown("self_harm")).isFalse();
    assertThat(CorpusCategories.severityOf("insult")).isEqualTo(ModerationSeverity.MEDIA);
  }
}
