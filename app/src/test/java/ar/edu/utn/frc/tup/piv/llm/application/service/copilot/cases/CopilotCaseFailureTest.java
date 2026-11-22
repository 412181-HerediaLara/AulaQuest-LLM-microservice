package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotTurnTask;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import org.junit.jupiter.api.Test;

/** Cada falla de un caso se traduce al código del turno. */
class CopilotCaseFailureTest {

  @Test
  void laRespuestaInvalidaDelGeneradorEsRespuestaInvalida() {
    assertThat(CopilotCaseFailure.codeOf(new InvalidAuthoringOutputException("mal")))
        .isEqualTo(CopilotTurnTask.INVALID_RESPONSE);
  }

  @Test
  void cualquierOtraFallaEsProveedorNoDisponible() {
    assertThat(CopilotCaseFailure.codeOf(new ModelUnavailableException("caído", null)))
        .isEqualTo(CopilotTurnTask.PROVIDER_UNAVAILABLE);
    assertThat(CopilotCaseFailure.codeOf(new IllegalStateException("otra")))
        .isEqualTo(CopilotTurnTask.PROVIDER_UNAVAILABLE);
  }
}
