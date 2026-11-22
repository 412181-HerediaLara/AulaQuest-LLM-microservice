package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.Model;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.Notice;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluatorNoticeService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class CourseEvaluatorNoticeControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);
  private static final Notice NOTICE = new Notice(UUID.randomUUID(), COURSE,
      new Model(UUID.randomUUID(), "gpt-a"), new Model(UUID.randomUUID(), "gpt-b"), Instant.now(), false);

  private final CourseEvaluatorNoticeService notices = mock(CourseEvaluatorNoticeService.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final MockMvc mvc = MockMvcBuilders
      .standaloneSetup(new CourseEvaluatorNoticeController(notices, courses))
      .setControllerAdvice(new ApiExceptionHandler())
      .addPlaceholderValue("app.api.private-path", "/api/llm")
      .build();

  CourseEvaluatorNoticeControllerTest() {
    when(courses.requireCourseManager(eq(COURSE), any())).thenReturn(ACTOR);
    when(courses.requireCourseEditor(eq(COURSE), any())).thenReturn(ACTOR);
  }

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
  void aServiceWithoutAPersonIsRejectedBeforeReadingTheCourse() throws Exception {
    SecurityContextHolder.clearContext();

    mvc.perform(get("/api/llm/courses/{id}/evaluator-change-notice", COURSE))
        .andExpect(status().isUnauthorized());
    org.mockito.Mockito.verifyNoInteractions(courses, notices);
  }

  @Test
  void thePendingNoticeNamesBothModels() throws Exception {
    when(notices.pending(COURSE)).thenReturn(Optional.of(NOTICE));

    mvc.perform(get("/api/llm/courses/{id}/evaluator-change-notice", COURSE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.kept_model").value("gpt-a"))
        .andExpect(jsonPath("$.offered_model").value("gpt-b"))
        .andExpect(jsonPath("$.offered_deployment_id").value(NOTICE.offered().id().toString()));
  }

  @Test
  void withoutANoticeTheReadIsNoContent() throws Exception {
    when(notices.pending(COURSE)).thenReturn(Optional.empty());

    mvc.perform(get("/api/llm/courses/{id}/evaluator-change-notice", COURSE))
        .andExpect(status().isNoContent());
  }

  @Test
  void theDecisionIsAnsweredWithTheNotice() throws Exception {
    when(notices.decide(COURSE, "SWITCH", ACTOR)).thenReturn(NOTICE);

    mvc.perform(post("/api/llm/courses/{id}/evaluator-change-notice/decision", COURSE)
            .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"SWITCH\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.kept_deployment_id").value(NOTICE.kept().id().toString()));
  }

  @Test
  void aDecisionWithoutANoticeIsNotFound() throws Exception {
    when(notices.decide(COURSE, "KEEP", ACTOR)).thenThrow(new ResourceNotFoundException("sin aviso"));

    mvc.perform(post("/api/llm/courses/{id}/evaluator-change-notice/decision", COURSE)
            .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"KEEP\"}"))
        .andExpect(status().isNotFound());
  }

  @Test
  void aCertifiedTeamNoticeOffersNoSwitch() {
    Notice certified = new Notice(NOTICE.id(), COURSE, NOTICE.kept(), NOTICE.offered(), NOTICE.createdAt(), true);
    var response = CourseEvaluatorNoticeController.NoticeResponse.from(certified);

    assertThat(response.certification().certifiedTeam()).isTrue();
    assertThat(response.certification().switchAllowed()).isFalse();
    assertThat(CourseEvaluatorNoticeController.NoticeResponse.from(NOTICE).certification().switchAllowed()).isTrue();
  }
}
