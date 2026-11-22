package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CourseChallengeCalibration;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseChallengeCalibrationService;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeGoverning;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

class CourseChallengeCalibrationControllerTest {
  private final CourseChallengeCalibrationService service = mock(CourseChallengeCalibrationService.class);
  private final GoldenSetAuthorization identity = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final CourseChallengeCalibrationController controller =
      new CourseChallengeCalibrationController(service, identity, courses);
  private final UUID course = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("gateway", UUID.randomUUID(), "req", "trace");

  @Test
  void listsTheChallengesAfterCheckingTheCourseTeacher() {
    UUID challenge = UUID.randomUUID(), run = UUID.randomUUID();
    Instant frozenAt = Instant.parse("2026-11-17T10:15:30Z");
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(service.list(course, actor)).thenReturn(List.of(new CourseChallengeCalibrationService.Item(
        new CourseChallengeCalibration(challenge, ChallengeGoverning.FROZEN, run, "EXPIRED", frozenAt, true),
        true)));

    var response = controller.list(course);

    verify(courses).requireCourseTeacher(course, actor);
    var item = response.challenges().get(0);
    assertThat(item.challengeId()).isEqualTo(challenge);
    assertThat(item.calibration().governing()).isEqualTo("FROZEN");
    assertThat(item.calibration().calibrationRunId()).isEqualTo(run);
    assertThat(item.calibration().state()).isEqualTo("EXPIRED");
    assertThat(item.calibration().frozenAt()).isEqualTo(frozenAt);
    assertThat(item.calibration().courseCalibrationNewer()).isTrue();
    assertThat(item.copilotSessionActive()).isTrue();
  }

  @Test
  void serializesSnakeCaseAndOmitsWhatTheChallengeDoesNotHave() throws Exception {
    UUID challenge = UUID.randomUUID();
    when(identity.requirePermittedUser()).thenReturn(actor);
    when(service.list(course, actor)).thenReturn(List.of(new CourseChallengeCalibrationService.Item(
        new CourseChallengeCalibration(challenge, ChallengeGoverning.INHERITS, null, null, null, false), false)));

    mvc().perform(get("/api/llm/courses/{course}/calibration/challenges", course))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.challenges[0].challenge_id").value(challenge.toString()))
        .andExpect(jsonPath("$.challenges[0].governing").value("INHERITS"))
        .andExpect(jsonPath("$.challenges[0].course_calibration_newer").value(false))
        .andExpect(jsonPath("$.challenges[0].copilot_session_active").value(false))
        .andExpect(jsonPath("$.challenges[0].calibration_run_id").doesNotExist())
        .andExpect(jsonPath("$.challenges[0].state").doesNotExist())
        .andExpect(jsonPath("$.challenges[0].frozen_at").doesNotExist());
  }

  @Test
  void aCallerWhoIsNotTeacherOfTheCourseGets403AsProblemDetailAndNothingIsRead() throws Exception {
    when(identity.requirePermittedUser()).thenReturn(actor);
    doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "No es docente del curso"))
        .when(courses).requireCourseTeacher(course, actor);

    mvc().perform(get("/api/llm/courses/{course}/calibration/challenges", course))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.status").value(403));
    verify(service, never()).list(course, actor);
  }

  private MockMvc mvc() {
    return MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();
  }
}
