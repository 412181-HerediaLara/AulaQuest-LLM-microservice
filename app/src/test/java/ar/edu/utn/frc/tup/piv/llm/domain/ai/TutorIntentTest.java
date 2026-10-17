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
  void askingForTheSolutionAndManipulatingGetTheSameNoticeAsTheInputGuard() {
    assertThat(TutorIntent.ASKS_SOLUTION.notice()).isEqualTo(InputGuard.SAFE_REDIRECT);
    assertThat(TutorIntent.MANIPULATION.notice()).isEqualTo(InputGuard.SAFE_REDIRECT);
    assertThat(TutorIntent.OFF_TOPIC.notice())
        .contains("desafío")
        .contains("challenge");
    assertThat(TutorIntent.OFFENSIVE.notice())
        .contains("respeto")
        .contains("respectful");
  }

  @Test
  void blockingNoticesAreBilingualContainingSpanishAndEnglish() {
    for (TutorIntent intent : TutorIntent.values()) {
      if (intent.blocks()) {
        assertThat(intent.notice()).contains(" / ");
      }
    }
  }
}
