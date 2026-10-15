package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SkillIncidentReprocessingException;
import ar.edu.utn.frc.tup.piv.llm.application.service.SkillIncidentReprocessingService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;

/** Mapeo RFC 7807 del endpoint administrativo de reproceso de incidentes. */
class SkillIncidentReprocessingExceptionHandlerTest {

  private final SkillIncidentReprocessingExceptionHandler handler =
      new SkillIncidentReprocessingExceptionHandler();
  private final MockHttpServletRequest request = new MockHttpServletRequest(
      "POST", "/api/llm/admin/skill-incidents/incident/reprocess");

  @Test
  void missingIncidentSkillVersionOrAttemptIs404() {
    assertThat(problem(SkillIncidentReprocessingService.INCIDENT_NOT_FOUND).getStatus())
        .isEqualTo(HttpStatus.NOT_FOUND.value());
    assertThat(problem(SkillIncidentReprocessingService.SKILL_VERSION_NOT_FOUND).getStatus())
        .isEqualTo(HttpStatus.NOT_FOUND.value());
    assertThat(problem(SkillIncidentReprocessingService.ATTEMPT_NOT_FOUND).getStatus())
        .isEqualTo(HttpStatus.NOT_FOUND.value());
  }

  @Test
  void stateConflictsAre409() {
    assertThat(problem(SkillIncidentReprocessingService.INCIDENT_NOT_REPROCESSABLE).getStatus())
        .isEqualTo(HttpStatus.CONFLICT.value());
    assertThat(problem(SkillIncidentReprocessingService.SKILL_VERSION_NOT_INVOCABLE).getStatus())
        .isEqualTo(HttpStatus.CONFLICT.value());
    assertThat(problem(SkillIncidentReprocessingService.REPROCESSING_ALREADY_OPEN).getStatus())
        .isEqualTo(HttpStatus.CONFLICT.value());
  }

  @Test
  void invalidRequestIs400() {
    assertThat(problem(SkillIncidentReprocessingService.REPROCESS_REQUEST_INVALID).getStatus())
        .isEqualTo(HttpStatus.BAD_REQUEST.value());
  }

  @Test
  void dispatchFailureIs500() {
    assertThat(problem(SkillIncidentReprocessingService.REPROCESSING_FAILED).getStatus())
        .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
  }

  @Test
  void problemCarriesStableTypeInstanceAndLowercaseError() {
    var problem = problem(SkillIncidentReprocessingService.REPROCESSING_ALREADY_OPEN);

    assertThat(problem.getType().toString())
        .isEqualTo("urn:tpi:llm:problem:skill-incident-reprocessing");
    assertThat(problem.getInstance().toString())
        .isEqualTo("/api/llm/admin/skill-incidents/incident/reprocess");
    assertThat(problem.getTitle()).isEqualTo(HttpStatus.CONFLICT.getReasonPhrase());
    assertThat(problem.getDetail()).isEqualTo("detalle seguro");
    assertThat(problem.getProperties())
        .containsEntry("error", SkillIncidentReprocessingService.REPROCESSING_ALREADY_OPEN.toLowerCase());
  }

  private org.springframework.http.ProblemDetail problem(String code) {
    return handler.reprocessingFailure(
        new SkillIncidentReprocessingException(code, "detalle seguro"), request);
  }
}
