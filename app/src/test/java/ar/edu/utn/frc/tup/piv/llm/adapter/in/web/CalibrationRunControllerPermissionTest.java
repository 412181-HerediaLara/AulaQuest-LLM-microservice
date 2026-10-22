package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CalibrationStatusAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunView;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRunService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluatorCalibrationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Contrato HTTP del permiso de calibración: 202, 409, 404 y 503. */
class CalibrationRunControllerPermissionTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();

  private static final String BODY =
      "{\"rubric_version_id\":\"" + UUID.randomUUID()
          + "\",\"golden_set_version_id\":\"" + UUID.randomUUID() + "\"}";

  private record Fixture(MockMvc mvc, CalibrationRunService service) { }

  private static Fixture fixture(CalibrationPermission permission) {
    var service = mock(CalibrationRunService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var deployments = mock(ProviderCredentialRepository.class);
    var evaluators = mock(CourseEvaluatorCalibrationService.class);
    var controller =
        new CalibrationRunController(
            service,
            auth,
            mock(CourseAuthorization.class),
            deployments,
            mock(CalibrationResourceAuthorization.class),
            evaluators,
            mock(CalibrationStatusAuthorization.class));
    when(auth.requireHumanTeacherOrService())
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));
    when(evaluators.courseEvaluator(COURSE))
        .thenReturn(Optional.of(UUID.randomUUID()));
    var guard = new CourseAiGuard(id -> CourseAiMode.NO_AI, id -> permission);
    controller.setCourseAiGuard(guard);
    MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();
    return new Fixture(mvc, service);
  }

  @Test
  void aPendingRequestQueuesTheRun() throws Exception {
    Fixture fixture = fixture(CalibrationPermission.ALLOWED);
    when(fixture.service().enqueue(any(CalibrationRunService.EnqueueRequest.class)))
        .thenReturn(new CalibrationRunView(UUID.randomUUID(), "QUEUED", 0));

    fixture.mvc()
        .perform(post("/api/llm/courses/{course}/calibrations", COURSE)
            .header("Idempotency-Key", KEY.toString())
            .header("X-Request-Id", "req-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(BODY))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.state").value("QUEUED"));

    verify(fixture.service()).enqueue(any(CalibrationRunService.EnqueueRequest.class));
  }

  @Test
  void aDeniedCohortIsA409() throws Exception {
    Fixture fixture = fixture(CalibrationPermission.DENIED);

    fixture.mvc()
        .perform(post("/api/llm/courses/{course}/calibrations", COURSE)
            .header("Idempotency-Key", KEY.toString())
            .header("X-Request-Id", "req-2")
            .contentType(MediaType.APPLICATION_JSON)
            .content(BODY))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_AI_DISABLED"))
        .andExpect(jsonPath("$.error").value("ai_disabled"));

    verify(fixture.service(), never()).enqueue(any());
  }

  @Test
  void aMissingCohortIsA404() throws Exception {
    Fixture fixture = fixture(CalibrationPermission.NOT_FOUND);

    fixture.mvc()
        .perform(post("/api/llm/courses/{course}/calibrations", COURSE)
            .header("Idempotency-Key", KEY.toString())
            .header("X-Request-Id", "req-3")
            .contentType(MediaType.APPLICATION_JSON)
            .content(BODY))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("LLM_COURSE_COHORT_NOT_FOUND"))
        .andExpect(jsonPath("$.params.courseCohortId").value(COURSE.toString()))
        .andExpect(jsonPath("$.errors").isEmpty())
        .andExpect(jsonPath("$.timestamp").isNotEmpty())
        .andExpect(jsonPath("$.error").value("course_cohort_not_found"))
        .andExpect(jsonPath("$.type")
            .value("urn:tpi:llm:problem:course-cohort-not-found"));

    verify(fixture.service(), never()).enqueue(any());
  }

  @Test
  void anUnavailableDependencyIsA503() throws Exception {
    Fixture fixture = fixture(CalibrationPermission.UNAVAILABLE);

    fixture.mvc()
        .perform(post("/api/llm/courses/{course}/calibrations", COURSE)
            .header("Idempotency-Key", KEY.toString())
            .header("X-Request-Id", "req-4")
            .contentType(MediaType.APPLICATION_JSON)
            .content(BODY))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
        .andExpect(jsonPath("$.params.dependency").value("courses"))
        .andExpect(jsonPath("$.params.courseCohortId").value(COURSE.toString()))
        .andExpect(jsonPath("$.errors").isEmpty())
        .andExpect(jsonPath("$.timestamp").isNotEmpty())
        .andExpect(jsonPath("$.error").value("calibration_dependency_unavailable"))
        .andExpect(jsonPath("$.type")
            .value("urn:tpi:llm:problem:calibration-dependency-unavailable"));

    verify(fixture.service(), never()).enqueue(any());
  }
}
