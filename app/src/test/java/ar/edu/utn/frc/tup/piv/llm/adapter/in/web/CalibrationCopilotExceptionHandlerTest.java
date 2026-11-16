package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** Cada código del copiloto sale con su estado, su {@code code}, sus motivos y sin texto interno en el {@code detail}. */
class CalibrationCopilotExceptionHandlerTest {

  private static final String INTERNAL = "SECRETO interno: prompt del sistema y SQL";

  private final CalibrationCopilotExceptionHandler handler = new CalibrationCopilotExceptionHandler();
  private final HttpServletRequest request = org.mockito.Mockito.mock(HttpServletRequest.class);

  @Test
  void laRevisionVencidaDaConflictoConLaVigente() {
    ProblemDetail problem = handler.copilot(new CopilotException.Conflict("COPILOT_REVISION_CONFLICT", INTERNAL, 7L),
        request);

    assertThat(problem.getStatus()).isEqualTo(409);
    assertThat(problem.getProperties()).containsEntry("code", "COPILOT_REVISION_CONFLICT")
        .containsEntry("current_revision", 7L);
    assertThat(problem.getDetail()).doesNotContain("SECRETO", "SQL");
  }

  @Test
  void lasValidacionesVuelvenErrorsConPathYCodigo() {
    ProblemDetail problem = handler.copilot(new CopilotException.Validation(INTERNAL, "text", "TOO_LONG"), request);

    assertThat(problem.getStatus()).isEqualTo(400);
    assertThat(problem.getProperties()).containsEntry("code", "COPILOT_VALIDATION");
    assertThat(problem.getProperties().get("errors")).isEqualTo(List.of(java.util.Map.of("path", "text", "code",
        "TOO_LONG")));
    assertThat(problem.getProperties()).doesNotContainKey("current_revision");
    assertThat(problem.getDetail()).doesNotContain("SECRETO");
  }

  @Test
  void cadaCodigoTieneSuEstadoDelContrato() {
    assertThat(handler.copilot(new CopilotException.NotFound("COPILOT_SESSION_NOT_FOUND", INTERNAL), request)
        .getStatus()).isEqualTo(404);
    assertThat(handler.copilot(new CopilotException.NotFound("COPILOT_TURN_NOT_FOUND", INTERNAL), request)
        .getStatus()).isEqualTo(404);
    assertThat(handler.copilot(new CopilotException.Expired(INTERNAL), request).getStatus()).isEqualTo(410);
    assertThat(handler.copilot(new CopilotException.TurnLimit(INTERNAL), request).getStatus()).isEqualTo(429);
    assertThat(handler.copilot(new CopilotException.Conflict("COPILOT_TURN_IN_PROGRESS", INTERNAL), request)
        .getStatus()).isEqualTo(409);
    assertThat(handler.copilot(new CopilotException.Conflict("COPILOT_STAGE_INCOMPLETE", INTERNAL), request)
        .getStatus()).isEqualTo(409);
    assertThat(handler.copilot(new CopilotException.Conflict("COPILOT_HANDOFF_UNAVAILABLE", INTERNAL), request)
        .getStatus()).isEqualTo(409);
  }

  @Test
  void elRechazoPorCursoSinIAEsCopilotAiDisabled() {
    ProblemDetail problem = handler.aiDisabled(
        new CourseAiDisabledException(UUID.randomUUID(), AiCallDomain.CALIBRATION_COPILOT), request);

    assertThat(problem.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
    assertThat(problem.getProperties()).containsEntry("code", "COPILOT_AI_DISABLED");
  }

  @Test
  void lasFallasDeCasosSaleConSuCodigoYSuRevision() {
    ProblemDetail problem = handler.cases(new CopilotCaseException("COPILOT_REVISION_CONFLICT", INTERNAL, 9L), request);

    assertThat(problem.getStatus()).isEqualTo(409);
    assertThat(problem.getProperties()).containsEntry("code", "COPILOT_REVISION_CONFLICT")
        .containsEntry("current_revision", 9L);
    assertThat(problem.getDetail()).doesNotContain("SECRETO");
  }
}
