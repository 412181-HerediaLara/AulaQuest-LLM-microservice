package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatNoException;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** AC-1: requireAi lanza con NO_AI y UNKNOWN; no lanza con AI_ENABLED. allows devuelve lo mismo. */
class CourseAiGuardTest {

  private static final UUID COHORT = UUID.randomUUID();

  // --- requireAi con NO_AI ---

  @Test
  void requireAiLanzaConNoAi() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.NO_AI);

    assertThatThrownBy(() -> guard.requireAi(COHORT, AiCallDomain.GENERATOR))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(ex -> {
          CourseAiDisabledException e = (CourseAiDisabledException) ex;
          assertThat(e.courseCohortId()).isEqualTo(COHORT);
          assertThat(e.domain()).isEqualTo(AiCallDomain.GENERATOR);
          assertThat(e.getMessage()).isEqualTo("AI disabled for course");
        });
  }

  // --- requireAi con UNKNOWN ---

  @Test
  void requireAiLanzaConUnknown() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.UNKNOWN);

    assertThatThrownBy(() -> guard.requireAi(COHORT, AiCallDomain.TUTOR))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(ex -> {
          CourseAiDisabledException e = (CourseAiDisabledException) ex;
          assertThat(e.courseCohortId()).isEqualTo(COHORT);
          assertThat(e.domain()).isEqualTo(AiCallDomain.TUTOR);
        });
  }

  // --- requireAi con AI_ENABLED ---

  @Test
  void requireAiNoLanzaConAiEnabled() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.AI_ENABLED);

    assertThatNoException().isThrownBy(() -> guard.requireAi(COHORT, AiCallDomain.GENERATOR));
  }

  // --- allows con AI_ENABLED ---

  @Test
  void allowsDevuelveTrueConAiEnabled() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.AI_ENABLED);

    assertThat(guard.allows(COHORT)).isTrue();
  }

  // --- allows con NO_AI ---

  @Test
  void allowsDevuelveFalseConNoAi() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.NO_AI);

    assertThat(guard.allows(COHORT)).isFalse();
  }

  // --- allows con UNKNOWN ---

  @Test
  void allowsDevuelveFalseConUnknown() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.UNKNOWN);

    assertThat(guard.allows(COHORT)).isFalse();
  }

  // --- allows con null ---

  @Test
  void allowsDevuelveFalseConCohortNull() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.AI_ENABLED);

    assertThat(guard.allows(null)).isFalse();
  }

  // --- allows cuando el puerto lanza ---

  @Test
  void allowsDevuelveFalseSiElPuertoLanza() {
    CourseAiGuard guard = new CourseAiGuard(id -> {
      throw new RuntimeException("courses caido");
    });

    assertThat(guard.allows(COHORT)).isFalse();
  }

  // --- domain UNATTRIBUTED cuando se pasa null ---

  @Test
  void requireAiUsaUnattributedCuandoDomainEsNull() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.NO_AI);

    assertThatThrownBy(() -> guard.requireAi(COHORT, null))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(ex -> {
          CourseAiDisabledException e = (CourseAiDisabledException) ex;
          assertThat(e.domain()).isEqualTo(AiCallDomain.UNATTRIBUTED);
        });
  }

  // --- modo resuelto para distinguir NO_AI de UNKNOWN ---

  @Test
  void modeOfDevuelveElEstadoResuelto() {
    assertThat(new CourseAiGuard(id -> CourseAiMode.NO_AI).modeOf(COHORT))
        .isEqualTo(CourseAiMode.NO_AI);
    assertThat(new CourseAiGuard(id -> CourseAiMode.AI_ENABLED).modeOf(COHORT))
        .isEqualTo(CourseAiMode.AI_ENABLED);
  }

  @Test
  void modeOfResuelveUnknownSinCohorteOPuertoCaido() {
    CourseAiGuard guard = new CourseAiGuard(id -> {
      throw new RuntimeException("courses caido");
    });

    assertThat(guard.modeOf(COHORT)).isEqualTo(CourseAiMode.UNKNOWN);
    assertThat(guard.modeOf(null)).isEqualTo(CourseAiMode.UNKNOWN);
  }
}
