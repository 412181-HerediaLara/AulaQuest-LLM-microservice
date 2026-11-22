package ar.edu.utn.frc.tup.piv.llm.it;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMetricsService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Métricas de una corrida del curso por HTTP: éxito, recurso de otro curso, sin permiso y falla del servidor. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class CalibrationRunMetricsIT extends AbstractIntegrationIT {
  @MockBean private CalibrationMetricsService metrics;
  @MockBean private GoldenSetAuthorization identity;
  @MockBean private CourseAuthorization courses;

  private final UUID course = UUID.randomUUID();
  private final UUID run = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("admin-service", TEACHER, "req", "trace");

  @BeforeEach
  void isolateMocksAndAuthorization() {
    reset(metrics, identity, courses);
    when(identity.requirePermittedUser()).thenReturn(actor);
  }

  @Test
  void metricsReturn2xx() throws Exception {
    when(metrics.find(course, run)).thenReturn(List.of());
    when(metrics.findDimensions(course, run)).thenReturn(List.of());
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

  @Test
  void aCallerWhoIsNotTeacherOfTheCourseIsForbidden() throws Exception {
    doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "No es docente del curso"))
        .when(courses).requireCourseTeacher(course, actor);
    mvc.perform(asHumanTeacher(get("/api/llm/courses/{course}/calibrations/{run}/metrics", course, run), course)
            .header("X-Request-Id", "req-metrics-403"))
        .andExpect(status().isForbidden());
  }

  @Test
  void aServerFailureIs5xx() throws Exception {
    when(metrics.find(course, run)).thenThrow(
        CatalogCodes.unavailable("Dependencia de calibración no disponible", "courses", null));
    mvc.perform(asHumanTeacher(get("/api/llm/courses/{course}/calibrations/{run}/metrics", course, run), course)
            .header("X-Request-Id", "req-metrics-503"))
        .andExpect(status().isServiceUnavailable());
  }
}
