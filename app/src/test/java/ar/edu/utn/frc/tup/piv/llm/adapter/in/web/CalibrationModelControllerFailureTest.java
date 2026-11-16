package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationModelChoicesService;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationDependencyUnavailableException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Cuando Cursos o la base fallan, la lectura de modelos responde 5xx como problema y no 200 vacío. */
class CalibrationModelControllerFailureTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);

  private final CalibrationModelChoicesService choices = mock(CalibrationModelChoicesService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final MockMvc mvc = MockMvcBuilders
      .standaloneSetup(new CalibrationModelController(choices, auth, courses))
      .setControllerAdvice(new ApiExceptionHandler())
      .addPlaceholderValue("app.api.private-path", "/api/llm")
      .build();

  CalibrationModelControllerFailureTest() {
    when(auth.requirePermittedUser()).thenReturn(ACTOR);
  }

  @Test
  void coursesDownWhileCheckingTheTeacherIsA503AndTheServiceIsNeverCalled() throws Exception {
    doThrow(new CalibrationDependencyUnavailableException(COURSE)).when(courses).requireCourseTeacher(COURSE, ACTOR);

    mvc.perform(get("/api/llm/courses/{id}/calibration-models", COURSE))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    verifyNoInteractions(choices);
  }

  @Test
  void aFailureReadingTheChoicesIsA503WithoutLeakingTheCause() throws Exception {
    when(choices.choices(COURSE, ACTOR.delegatedUserId())).thenThrow(new CalibrationDependencyUnavailableException(COURSE));

    mvc.perform(get("/api/llm/courses/{id}/calibration-models", COURSE))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
  }
}
