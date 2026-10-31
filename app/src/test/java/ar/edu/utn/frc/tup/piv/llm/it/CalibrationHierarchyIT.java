package ar.edu.utn.frc.tup.piv.llm.it;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationHierarchyService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMetricsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRebaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeCalibrationService;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeOverlay;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Exercises hierarchical HTTP success, validation and server-error responses. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class CalibrationHierarchyIT extends AbstractIntegrationIT {
  @MockBean private ChallengeCalibrationService challenges;
  @MockBean private CalibrationHierarchyService hierarchy;
  @MockBean private CalibrationRebaseService rebase;
  @MockBean private CalibrationMetricsService metrics;
  @MockBean private GoldenSetAuthorization identity;
  @MockBean private CourseAuthorization courses;

  private final UUID course = UUID.randomUUID();
  private final UUID challenge = UUID.randomUUID();
  private final UUID run = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("admin-service", TEACHER, "req", "trace");
  private final ChallengeOverlay overlay = new ChallengeOverlay(UUID.randomUUID(), course,
      challenge, UUID.randomUUID(), "REVIEW_REQUIRED", 1, "INHERITED");

  @BeforeEach
  void isolateMocksAndAuthorization() {
    reset(challenges, hierarchy, rebase, metrics, identity, courses);
    when(identity.requirePermittedUser()).thenReturn(actor);
  }

  @Test
  void createReturns2xxAndInvalidBodyReturns4xx() throws Exception {
    when(challenges.create(any(), any(), any(), any())).thenReturn(overlay);
    mvc.perform(asHumanTeacher(post("/api/llm/courses/{course}/challenge-calibrations", course), course)
            .header("X-Request-Id", "req-create")
            .contentType("application/json")
            .content("{\"challengeId\":\"" + challenge + "\",\"baselineRunId\":\"" + run
                + "\"}"))
        .andExpect(status().isOk());

    reset(challenges);
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(challenges.create(any(), any(), any(), any())).thenThrow(
        new CalibrationRejectedException("CALIBRATION_OVERLAY_INVALID", "El overlay no es válido"));
    mvc.perform(asHumanTeacher(post("/api/llm/courses/{course}/challenge-calibrations", course), course)
            .header("X-Request-Id", "req-invalid")
            .contentType("application/json")
            .content("{\"challengeId\":\"" + challenge + "\",\"baselineRunId\":null}"))
        .andExpect(status().isUnprocessableEntity());
  }

  @Test
  void everyReadAndMutationRouteReturns2xxAndServerFailureIs5xx() throws Exception {
    when(challenges.update(any(), any(), any(), any())).thenReturn(overlay);
    when(rebase.rebase(any(), any(), any(), anyLong(), any())).thenReturn(overlay);
    when(hierarchy.overlay(course, challenge)).thenReturn(overlay);
    doThrow(CatalogCodes.unavailable("Dependencia de calibración no disponible", "courses", null))
        .when(challenges).update(any(), any(), any(), any());

    mvc.perform(asHumanTeacher(put("/api/llm/courses/{course}/challenge-calibrations/{challenge}/draft", course,
            challenge), course)
            .header("X-Request-Id", "req-draft")
            .contentType("application/json")
            .content("{\"skills\":[],\"dimensions\":[]}"))
        .andExpect(status().isServiceUnavailable());
    reset(challenges);
    when(challenges.update(any(), any(), any(), any())).thenReturn(overlay);
    mvc.perform(asHumanTeacher(put("/api/llm/courses/{course}/challenge-calibrations/{challenge}/draft", course,
            challenge), course)
            .header("X-Request-Id", "req-draft-ok")
            .contentType("application/json")
            .content("{\"skills\":[],\"dimensions\":[]}"))
        .andExpect(status().isOk());
    mvc.perform(asHumanTeacher(post("/api/llm/courses/{course}/challenge-calibrations/{challenge}/rebase", course,
            challenge), course)
            .header("X-Request-Id", "req-rebase")
            .contentType("application/json")
            .content("{\"baselineRunId\":\"" + run + "\",\"expectedRevision\":1}"))
        .andExpect(status().isOk());
    mvc.perform(asHumanTeacher(get("/api/llm/courses/{course}/challenge-calibrations/{challenge}/reviews", course,
            challenge), course).header("X-Request-Id", "req-review"))
        .andExpect(status().isOk());
    mvc.perform(asHumanTeacher(get("/api/llm/courses/{course}/calibrations/{run}/metrics", course, run), course)
            .header("X-Request-Id", "req-metrics"))
        .andExpect(status().isOk());
  }

  @Test
  void metricsResourceFromAnotherCourseIsNotFound() throws Exception {
    when(metrics.find(course, run)).thenThrow(
        new ResponseStatusException(HttpStatus.NOT_FOUND, "Calibration resource not found"));
    mvc.perform(asHumanTeacher(get("/api/llm/courses/{course}/calibrations/{run}/metrics", course, run), course)
            .header("X-Request-Id", "req-metrics-foreign"))
        .andExpect(status().isNotFound());
  }
}
