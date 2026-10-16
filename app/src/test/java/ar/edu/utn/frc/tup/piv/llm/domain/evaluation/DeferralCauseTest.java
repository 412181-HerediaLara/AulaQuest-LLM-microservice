package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Matriz motivo -> causa tipada de D-162. Fija el mapeo aprobado y exige que
 * un motivo desconocido falle en vez de caer en una causa por defecto. */
class DeferralCauseTest {

  @ParameterizedTest
  @CsvSource({
    "RUBRIC_UNAVAILABLE, CALIBRATION_UNAVAILABLE",
    "MODEL_UNAVAILABLE, EVALUATOR_UNAVAILABLE",
    "INVALID_MODEL_RESPONSE, EVALUATOR_UNAVAILABLE",
    "UNEXPECTED_ERROR, EVALUATOR_UNAVAILABLE"
  })
  @DisplayName("cada motivo de diferimiento tiene su causa tipada explícita")
  void mapsEachReasonToItsApprovedCause(String reason, DeferralCause expected) {
    assertThat(DeferralCause.fromReason(reason)).isEqualTo(expected);
  }

  @Test
  @DisplayName("un motivo nulo no se mapea en silencio")
  void nullReasonFailsLoudly() {
    assertThatThrownBy(() -> DeferralCause.fromReason(null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("un motivo desconocido no cae en una causa por defecto")
  void unknownReasonFailsLoudly() {
    assertThatThrownBy(() -> DeferralCause.fromReason("RETRY_DEFERRED"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("RETRY_DEFERRED");
  }

  @Test
  @DisplayName("sólo las causas con productor en Fase 4 se declaran producibles")
  void onlyReachableCausesHaveAProducerInPhase4() {
    assertThat(DeferralCause.CALIBRATION_UNAVAILABLE.hasProducerInPhase4()).isTrue();
    assertThat(DeferralCause.EVALUATOR_UNAVAILABLE.hasProducerInPhase4()).isTrue();
    // Sin productor en F4: su disparador llega desde calibración/seguridad.
    assertThat(DeferralCause.CALIBRATION_RECALIBRATION_REQUIRED.hasProducerInPhase4()).isFalse();
    assertThat(DeferralCause.PROFILE_SECURITY_SUSPENDED.hasProducerInPhase4()).isFalse();
  }

  @Test
  @DisplayName("el cuarteto aprobado está completo en el enum")
  void enumFixesTheApprovedQuartet() {
    assertThat(DeferralCause.values())
        .containsExactly(
            DeferralCause.CALIBRATION_UNAVAILABLE,
            DeferralCause.EVALUATOR_UNAVAILABLE,
            DeferralCause.CALIBRATION_RECALIBRATION_REQUIRED,
            DeferralCause.PROFILE_SECURITY_SUSPENDED);
  }
}
