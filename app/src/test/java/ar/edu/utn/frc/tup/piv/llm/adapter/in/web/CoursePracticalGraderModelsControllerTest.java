package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.PracticalGraderModelsService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PracticalGraderAllowedModels.Model;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The teacher reads the admitted models with the same guard as the personal keys of the course. */
class CoursePracticalGraderModelsControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final String ROUTE = "/api/llm/courses/{id}/practical-grader-models";
  private static final CallerIdentity TEACHER = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);

  private final PracticalGraderModelsService models = mock(PracticalGraderModelsService.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final GoldenSetAuthorization authorization = mock(GoldenSetAuthorization.class);
  private final MockMvc mvc = MockMvcBuilders
      .standaloneSetup(new CoursePracticalGraderModelsController(models, authorization, courses))
      .setControllerAdvice(new ApiExceptionHandler())
      .addPlaceholderValue("app.api.private-path", "/api/llm")
      .build();

  @BeforeEach
  void teacher() {
    String user = UUID.randomUUID().toString();
    var auth = UsernamePasswordAuthenticationToken.authenticated(
        user, null, List.of(new SimpleGrantedAuthority("ROLE_PROFESSOR")));
    auth.setDetails(new GatewayCallerDetails(user, "req-1", "trace-1", Set.of("PROFESSOR")));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void aCourseTeacherReadsTheAdmittedModels() throws Exception {
    when(courses.requireCourseManager(eq(COURSE), any())).thenReturn(TEACHER);
    when(models.list()).thenReturn(List.of(new Model("openai-compatible", "deepseek-v4.1-flash")));

    mvc.perform(get(ROUTE, COURSE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.models.length()").value(1))
        .andExpect(jsonPath("$.models[0].provider_key").value("openai-compatible"))
        .andExpect(jsonPath("$.models[0].model_id").value("deepseek-v4.1-flash"));
    verify(courses).requireCourseManager(eq(COURSE), any());
  }

  @Test
  void anEmptyListAdmitsAnyModelForTheTeacher() throws Exception {
    when(courses.requireCourseManager(eq(COURSE), any())).thenReturn(TEACHER);
    when(models.list()).thenReturn(List.of());

    mvc.perform(get(ROUTE, COURSE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.models").isArray())
        .andExpect(jsonPath("$.models.length()").value(0));
  }

  @Test
  void aCourseOfAnotherOrganizationIsNotReadable() throws Exception {
    when(courses.requireCourseManager(eq(COURSE), any())).thenThrow(new ResourceNotFoundException("otro"));

    mvc.perform(get(ROUTE, COURSE)).andExpect(status().isNotFound());
    verifyNoInteractions(models);
  }

  @Test
  void aServiceWithoutAPersonIsRejectedBeforeReadingTheCourse() throws Exception {
    SecurityContextHolder.clearContext();

    mvc.perform(get(ROUTE, COURSE)).andExpect(status().isUnauthorized());
    verifyNoInteractions(courses, models);
  }
}
