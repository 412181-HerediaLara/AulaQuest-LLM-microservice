package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class CalibrationRunAdmissionTest {
  private final CalibrationBudgetService budget = mock(CalibrationBudgetService.class);
  private final UUID draftId = UUID.randomUUID();
  private final UUID deploymentId = UUID.randomUUID();

  @Test
  void translatesTheUncertifiedProviderErrorIntoAnActionableConflict() {
    doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
        "PROVIDER_LIMITS_UNAVAILABLE"))
        .when(budget).requireProviderCapabilities(draftId, deploymentId);

    assertThatThrownBy(() -> CalibrationRunAdmission
        .requireCertifiedCapabilities(budget, draftId, deploymentId))
        .isInstanceOf(CalibrationConflictException.class)
        .satisfies(exception -> {
          var conflict = (CalibrationConflictException) exception;
          assertThat(conflict.code()).isEqualTo("PROVIDER_LIMITS_UNAVAILABLE");
          assertThat(conflict.getMessage()).contains("límites certificados");
          assertThat(conflict.getCause()).isInstanceOf(ResponseStatusException.class);
        });
  }

  @Test
  void keepsOtherProviderErrorsUntouched() {
    doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "OTHER_REASON"))
        .when(budget).requireProviderCapabilities(draftId, deploymentId);

    assertThatThrownBy(() -> CalibrationRunAdmission
        .requireCertifiedCapabilities(budget, draftId, deploymentId))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("OTHER_REASON");
  }

  @Test
  void admitsADeploymentWithCertifiedLimits() {
    assertThatCode(() -> CalibrationRunAdmission
        .requireCertifiedCapabilities(budget, draftId, deploymentId))
        .doesNotThrowAnyException();
  }

  @Test
  void reportsACourseWithoutAnEvaluatorAsAConflict() {
    assertThat(CalibrationRunAdmission.calibratedProviderUnavailable())
        .isInstanceOf(CalibrationConflictException.class)
        .satisfies(exception -> assertThat(
            ((CalibrationConflictException) exception).code())
            .isEqualTo("CALIBRATED_PROVIDER_UNAVAILABLE"));
  }
}
