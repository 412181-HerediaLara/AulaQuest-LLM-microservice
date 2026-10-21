package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures.fragment;
import static ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures.reviewedQuestion;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GeneratorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.DraftReviewService;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationRequestService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewStatus;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * AC-12: Endpoints del generador (crear pedido y regenerar pregunta) responden 409
 * AI_DISABLED con ProblemDetail ante cohortes sin IA (NO_AI, UNKNOWN).
 */
@DisplayName("Generation Controllers — Respuestas 409 sin IA (AC-12)")
class GenerationAiDisabledControllerTest {

  private static final String TRUSTED = "admin-service";
  private static final String SCOPE = "llm.generator.manage";
  private static final String KEY = "6f9619ff-8b86-d011-b42d-00c04fc964ff";
  private static final String BODY =
      """
      {"kind":"THEORY","total_questions":10,
       "type_percent":{"MULTIPLE_CHOICE":60,"TRUE_FALSE":20,"OPEN_ANSWER":20},
       "difficulty_percent":{"MEDIUM":100},
       "documents":[{"document_id":"11111111-1111-1111-1111-111111111111","page_from":1,"page_to":3}],
       "focus_topic":"listas","instructions":"Preguntas cortas"}""";

  private final GenerationRequestService requestService = mock(GenerationRequestService.class);
  private final DraftReviewService draftService = mock(DraftReviewService.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final CourseAiModePort modes = mock(CourseAiModePort.class);
  private final CourseAiGuard guard = new CourseAiGuard(modes);

  private final UUID course = UUID.randomUUID();
  private final UUID requestId = UUID.randomUUID();
  private final UUID questionId = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();

  private MockMvc requestMvc;
  private MockMvc draftMvc;

  @BeforeEach
  void setUp() {
    var requestController =
        new GenerationRequestController(
            requestService,
            new GeneratorGatewayAuthorization(TRUSTED, SCOPE),
            courses,
            "/api/llm",
            guard);
    requestMvc =
        MockMvcBuilders.standaloneSetup(requestController)
            .setControllerAdvice(new ApiExceptionHandler())
            .addPlaceholderValue("app.api.private-path", "/api/llm")
            .addFilters(new GatewayIdentityFilter())
            .build();

    var draftController =
        new GenerationDraftController(
            draftService,
            new GeneratorGatewayAuthorization(TRUSTED, SCOPE),
            courses,
            "/api/llm",
            guard);
    draftMvc =
        MockMvcBuilders.standaloneSetup(draftController)
            .setControllerAdvice(new ApiExceptionHandler())
            .addPlaceholderValue("app.api.private-path", "/api/llm")
            .addFilters(new GatewayIdentityFilter())
            .build();
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  private MockHttpServletRequestBuilder asTeacher(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", TRUSTED)
        .header("X-Service-Scopes", SCOPE)
        .header("X-Delegated-User", teacher.toString())
        .header("X-Request-Id", "req-gen-ai-disabled")
        .header("traceparent", "00-trace-gen-ai-disabled-01")
        .contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  void createRequestReturns409WhenCourseHasNoAi() throws Exception {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.NO_AI);
    String url = "/api/llm/v1/courses/" + course + "/generation-requests";

    requestMvc
        .perform(asTeacher(post(url).header("Idempotency-Key", KEY).content(BODY)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("urn:tpi:llm:problem:ai-disabled"))
        .andExpect(jsonPath("$.code").value("LLM_AI_DISABLED"))
        .andExpect(jsonPath("$.error").value("ai_disabled"))
        .andExpect(jsonPath("$.title").value("AI disabled"))
        .andExpect(jsonPath("$.detail").value("Este curso no usa IA."))
        .andExpect(jsonPath("$.course_cohort_id").value(course.toString()))
        .andExpect(jsonPath("$.request_id").value("req-gen-ai-disabled"))
        .andExpect(jsonPath("$.traceparent").value("00-trace-gen-ai-disabled-01"))
        .andExpect(content().string(not(containsString("NO_AI"))))
        .andExpect(content().string(not(containsString("UNKNOWN"))));

    verify(requestService, never()).request(any(), any(), any(), any());
  }

  @Test
  void createRequestReturns409WhenCourseModeIsUnknown() throws Exception {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.UNKNOWN);
    String url = "/api/llm/v1/courses/" + course + "/generation-requests";

    requestMvc
        .perform(asTeacher(post(url).header("Idempotency-Key", KEY).content(BODY)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_AI_DISABLED"))
        .andExpect(jsonPath("$.error").value("ai_disabled"))
        .andExpect(content().string(not(containsString("NO_AI"))))
        .andExpect(content().string(not(containsString("UNKNOWN"))));

    verify(requestService, never()).request(any(), any(), any(), any());
  }

  @Test
  void createRequestSucceedsWhenCourseHasAiEnabled() throws Exception {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    String url = "/api/llm/v1/courses/" + course + "/generation-requests";
    var pendingRequest = GenerationFixtures.request(GenerationStatus.PENDING, 0);
    when(requestService.request(eq(course), any(), eq(UUID.fromString(KEY)), any()))
        .thenReturn(new GenerationRequestService.Accepted(pendingRequest, true));

    requestMvc
        .perform(asTeacher(post(url).header("Idempotency-Key", KEY).content(BODY)))
        .andExpect(status().isAccepted());

    verify(requestService).request(eq(course), any(), eq(UUID.fromString(KEY)), any());
  }

  @Test
  void regenerateQuestionReturns409WhenCourseHasNoAi() throws Exception {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.NO_AI);
    String url =
        "/api/llm/v1/courses/"
            + course
            + "/generation-requests/"
            + requestId
            + "/draft/questions/"
            + questionId
            + "/regeneration";

    draftMvc
        .perform(asTeacher(post(url)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("urn:tpi:llm:problem:ai-disabled"))
        .andExpect(jsonPath("$.code").value("LLM_AI_DISABLED"))
        .andExpect(jsonPath("$.error").value("ai_disabled"))
        .andExpect(jsonPath("$.detail").value("Este curso no usa IA."))
        .andExpect(jsonPath("$.course_cohort_id").value(course.toString()))
        .andExpect(content().string(not(containsString("NO_AI"))))
        .andExpect(content().string(not(containsString("UNKNOWN"))));

    verify(draftService, never()).regenerateQuestion(any(), any(), any(), any());
  }

  @Test
  void regenerateQuestionReturns409WhenCourseModeIsUnknown() throws Exception {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.UNKNOWN);
    String url =
        "/api/llm/v1/courses/"
            + course
            + "/generation-requests/"
            + requestId
            + "/draft/questions/"
            + questionId
            + "/regeneration";

    draftMvc
        .perform(asTeacher(post(url)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_AI_DISABLED"))
        .andExpect(jsonPath("$.error").value("ai_disabled"))
        .andExpect(content().string(not(containsString("NO_AI"))))
        .andExpect(content().string(not(containsString("UNKNOWN"))));

    verify(draftService, never()).regenerateQuestion(any(), any(), any(), any());
  }

  @Test
  void regenerateQuestionSucceedsWhenCourseHasAiEnabled() throws Exception {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    String url =
        "/api/llm/v1/courses/"
            + course
            + "/generation-requests/"
            + requestId
            + "/draft/questions/"
            + questionId
            + "/regeneration";

    var question =
        reviewedQuestion(
            1,
            ReviewStatus.PENDING,
            fragment(UUID.randomUUID(), "a.pdf", 1, 0, "La clave primaria identifica cada tupla."));

    when(draftService.regenerateQuestion(eq(course), eq(requestId), eq(questionId), any()))
        .thenReturn(question);

    draftMvc.perform(asTeacher(post(url))).andExpect(status().isOk());

    verify(draftService).regenerateQuestion(eq(course), eq(requestId), eq(questionId), any());
  }

  @Test
  void unauthorizedCallerGetsAuthErrorNotAiDisabledOnCourseWithoutAi() throws Exception {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.NO_AI);
    String url = "/api/llm/v1/courses/" + course + "/generation-requests";

    requestMvc
        .perform(
            post(url)
                .header("Idempotency-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isUnauthorized())
        .andExpect(content().string(not(containsString("ai_disabled"))));

    verifyNoInteractions(modes);
    verify(requestService, never()).request(any(), any(), any(), any());
  }

  @Test
  void unauthorizedCallerCannotProbeAiModeWhenRegenerating() throws Exception {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.NO_AI);
    String url =
        "/api/llm/v1/courses/"
            + course
            + "/generation-requests/"
            + requestId
            + "/draft/questions/"
            + questionId
            + "/regeneration";

    draftMvc
        .perform(post(url).contentType(MediaType.APPLICATION_JSON))
        .andExpect(status().isUnauthorized())
        .andExpect(content().string(not(containsString("ai_disabled"))));

    verifyNoInteractions(modes);
  }
}
