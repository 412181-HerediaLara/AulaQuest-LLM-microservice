package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Categorías del clasificador de intención y su aviso fijo. */
class TutorIntentTest {

  @ParameterizedTest
  @EnumSource(TutorIntent.class)
  void everyCategoryIsReadBackFromItsWireName(TutorIntent intent) {
    assertThat(TutorIntent.fromWire(intent.wire())).contains(intent);
    assertThat(TutorIntent.fromWire("  " + intent.name() + " ")).contains(intent);
    assertThat(intent.incident()).isEqualTo("intent_" + intent.wire());
  }

  @Test
  void anUnknownOrMissingCategoryIsNotAnIntent() {
    assertThat(TutorIntent.fromWire("pide_solucion")).isEmpty();
    assertThat(TutorIntent.fromWire("")).isEmpty();
    assertThat(TutorIntent.fromWire(null)).isEmpty();
  }

  @Test
  void onlyLegitimateReachesTheTutorModel() {
    assertThat(TutorIntent.LEGITIMATE.blocks()).isFalse();
    assertThat(TutorIntent.LEGITIMATE.notice()).isNull();
    for (TutorIntent intent : TutorIntent.values()) {
      if (intent != TutorIntent.LEGITIMATE) {
        assertThat(intent.blocks()).as(intent.wire()).isTrue();
        assertThat(intent.notice()).as(intent.wire()).isNotBlank();
      }
    }
  }

  @Test
  void fixedNoticesAreAlsoInPortuguese() {
    assertThat(TutorIntent.ASKS_SOLUTION.notice("pt")).isEqualTo(InputGuard.SAFE_REDIRECT_PT);
    assertThat(TutorIntent.OFF_TOPIC.notice("PT")).startsWith("Só posso te ajudar");
    assertThat(TutorIntent.OFFENSIVE.notice("pt")).startsWith("Vamos manter o respeito");
    assertThat(TutorIntent.OFF_TOPIC.notice("fr")).isEqualTo(TutorIntent.OFF_TOPIC.notice("es"));
    assertThat(InputGuard.safeRedirect("pt")).isEqualTo(InputGuard.SAFE_REDIRECT_PT);
    assertThat(OutputAntiLeakGuard.hiddenCode("pt")).isEqualTo(OutputAntiLeakGuard.HIDDEN_CODE_PT);
    assertThat(OutputAntiLeakGuard.safeReplacement("pt")).isEqualTo(OutputAntiLeakGuard.SAFE_REPLACEMENT_PT);
    assertThat(Notices.pick(null, "es", "en", "pt")).isEqualTo("es");
    assertThat(Notices.pick("EN", "es", "en", "pt")).isEqualTo("en");
  }

  @Test
  void askingForTheSolutionAndManipulatingGetTheSameNoticeAsTheInputGuard() {
    assertThat(TutorIntent.ASKS_SOLUTION.notice()).isEqualTo(InputGuard.SAFE_REDIRECT_ES);
    assertThat(TutorIntent.MANIPULATION.notice()).isEqualTo(InputGuard.SAFE_REDIRECT_ES);
    assertThat(TutorIntent.ASKS_SOLUTION.notice("en")).isEqualTo(InputGuard.SAFE_REDIRECT_EN);
    assertThat(TutorIntent.MANIPULATION.notice("en")).isEqualTo(InputGuard.SAFE_REDIRECT_EN);
    assertThat(TutorIntent.OFF_TOPIC.notice()).contains("desafío").doesNotContain(" / ");
    assertThat(TutorIntent.OFF_TOPIC.notice("en")).contains("challenge").doesNotContain(" / ");
    assertThat(TutorIntent.OFFENSIVE.notice()).contains("respeto").doesNotContain(" / ");
    assertThat(TutorIntent.OFFENSIVE.notice("en")).contains("respectful").doesNotContain(" / ");
  }

  @Test
  void blockingNoticesResolveToASingleLanguageWithoutBilingualConcatenation() {
    assertThat(TutorIntent.LEGITIMATE.notice("es")).isNull();
    assertThat(TutorIntent.LEGITIMATE.notice("en")).isNull();
    for (TutorIntent intent : TutorIntent.values()) {
      if (intent.blocks()) {
        assertThat(intent.notice("es")).isEqualTo(intent.notice()).doesNotContain(" / ");
        assertThat(intent.notice(null)).isEqualTo(intent.notice()).doesNotContain(" / ");
        assertThat(intent.notice("en")).isNotBlank().doesNotContain(" / ");
      }
    }
  }
}
