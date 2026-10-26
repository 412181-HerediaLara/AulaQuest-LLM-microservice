package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** Covers the missing-overlay failure of the hierarchy read service. */
class CalibrationHierarchyServiceTest {
  @Test
  void aMissingOverlayAnswersTheEligibilityConflict() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    when(hierarchy.findOverlay(course, challenge)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> new CalibrationHierarchyService(hierarchy).overlay(course, challenge))
        .isInstanceOfSatisfying(CodedException.class, error -> {
          assertThat(error.code()).isEqualTo("CALIBRATION_CHALLENGE_NOT_ELIGIBLE");
          assertThat(LlmErrorCode.statusOf(error)).isEqualTo(HttpStatus.CONFLICT);
          assertThat(error.getMessage())
              .isEqualTo("La operación de verificación de calibración no pudo completarse.");
        });
  }
}
