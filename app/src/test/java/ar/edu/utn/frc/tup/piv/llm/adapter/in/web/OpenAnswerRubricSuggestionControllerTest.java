package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerRubricSuggesterPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerAiProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.RubricSuggestionService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricSuggestion;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Contrato HTTP del asistente de rúbricas tal como llega por el API Gateway (L5). */
class OpenAnswerRubricSuggestionControllerTest {

  private static final String BODY =
      """
      {"question_statement":"Explicá qué garantiza el aislamiento.",
       "grading_instructions":"Correcta si nombra el aislamiento.",
       "reference_answer":"Una transacción no ve los cambios intermedios de otra."}""";
  private static final RubricSuggestion SUGGESTION = new RubricSuggestion(
      "Correcta si explica que no se ven cambios intermedios.", "Sumé el puntaje parcial.",
      "x-ai/grok", "open-answer-rubric-suggestion-v1");

  private final UUID course = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final String path = "/api/llm/v1/courses/" + course + "/open-answer-rubric-suggestions";
  private final OpenAnswerRubricSuggesterPort model = mock(OpenAnswerRubricSuggesterPort.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = mvc(true);
    when(model.suggest(anyString(), any(), any(), any())).thenReturn(SUGGESTION);
  }

  @SuppressWarnings("unchecked")
  private MockMvc mvc(boolean aiPathEnabled) {
    ObjectProvider<OpenAnswerRubricSuggesterPort> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(model);
    var ai = new OpenAnswerAiProperties(
        aiPathEnabled, Duration.ofSeconds(8), Duration.ofSeconds(15), Duration.ofSeconds(2), null);
    var controller = new OpenAnswerRubricSuggestionController(
        new RubricSuggestionService(provider, ai), courses);
    return MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .addFilters(new GatewayIdentityFilter())
        .build();
  }

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void aCourseTeacherGetsTheSuggestionInSnakeCase() throws Exception {
    mvc.perform(asTeacher(post(path)).content(BODY))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.grading_instructions").value(SUGGESTION.gradingInstructions()))
        .andExpect(jsonPath("$.rationale").value(SUGGESTION.rationale()))
        .andExpect(jsonPath("$.model").value("x-ai/grok"))
        .andExpect(jsonPath("$.prompt_version").value("open-answer-rubric-suggestion-v1"))
        .andExpect(jsonPath("$.gradingInstructions").doesNotExist());

    verify(courses).requireCourseMutation(eq(course),
        argThat(actor -> teacher.equals(actor.delegatedUserId())));
    verify(model).suggest(eq("Explicá qué garantiza el aislamiento."),
        eq("Correcta si nombra el aislamiento."),
        eq("Una transacción no ve los cambios intermedios de otra."), any());
  }

  @Test
  void onlyTheStatementIsRequired() throws Exception {
    mvc.perform(asTeacher(post(path)).content("{\"question_statement\":\"¿Qué es X?\"}"))
        .andExpect(status().isOk());

    verify(model).suggest(eq("¿Qué es X?"), eq(null), eq(null), any());
  }

  @Test
  void withoutStatementItIsABadRequestThatDoesNotEchoTheTexts() throws Exception {
    mvc.perform(asTeacher(post(path)).content("{\"grading_instructions\":\"texto secreto del docente\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"))
        .andExpect(jsonPath("$.violations[0]").value("question_statement es obligatorio"))
        .andExpect(content().string(not(containsString("texto secreto"))));
    verify(model, never()).suggest(anyString(), any(), any(), any());
  }

  @Test
  void aBrokenBodyIsABadRequest() throws Exception {
    mvc.perform(asTeacher(post(path)).content("{no es json"))
        .andExpect(status().isBadRequest());
    verify(model, never()).suggest(anyString(), any(), any(), any());
  }

  @Test
  void someoneWhoCannotEditTheCourseIsForbiddenBeforeAnyCall() throws Exception {
    doThrow(LlmErrorCode.FORBIDDEN.exception("El actor no tiene permisos de escritura en este curso"))
        .when(courses).requireCourseMutation(eq(course), any());

    mvc.perform(asTeacher(post(path)).content(BODY))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.status").value(403));
    verify(model, never()).suggest(anyString(), any(), any(), any());
  }

  @Test
  void withoutIdentityItIsUnauthorized() throws Exception {
    mvc.perform(post(path).header("X-Request-Id", "req-1")
            .contentType(MediaType.APPLICATION_JSON).content(BODY))
        .andExpect(status().isUnauthorized());
    verify(model, never()).suggest(anyString(), any(), any(), any());
  }

  @Test
  void aCourseWithoutAiAnswersConflict() throws Exception {
    when(model.suggest(anyString(), any(), any(), any()))
        .thenThrow(new CourseAiDisabledException(course, AiCallDomain.GENERATOR));

    mvc.perform(asTeacher(post(path)).content(BODY))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("ai_disabled"))
        .andExpect(jsonPath("$.detail").value("Este curso no usa IA."))
        .andExpect(jsonPath("$.course_cohort_id").value(course.toString()));
  }

  @Test
  void withTheAiPathOffTheConflictDoesNotBlameTheCourse() throws Exception {
    mvc(false).perform(asTeacher(post(path)).content(BODY))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.error").value("ai_disabled"))
        .andExpect(jsonPath("$.code").value("AI_DISABLED"))
        .andExpect(jsonPath("$.title").value("AI disabled"))
        .andExpect(jsonPath("$.detail").value(
            "El asistente de rúbricas no está disponible. Escribí la rúbrica o elegí una predefinida."))
        .andExpect(jsonPath("$.course_cohort_id").doesNotExist())
        .andExpect(content().string(not(containsString("curso no usa IA"))));
    verify(model, never()).suggest(anyString(), any(), any(), any());
  }

  @Test
  void anExhaustedBudgetAnswersTooManyRequests() throws Exception {
    when(model.suggest(anyString(), any(), any(), any()))
        .thenThrow(new BudgetExceededException(ModelFunction.GENERATOR, "cuota agotada"));

    mvc.perform(asTeacher(post(path)).content(BODY))
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.error").value("budget_exceeded"));
  }

  @Test
  void aModelThatDoesNotAnswerInTimeIsAServiceUnavailableWithoutDetails() throws Exception {
    when(model.suggest(anyString(), any(), any(), any()))
        .thenThrow(new ModelTimeoutException("superó 8000ms con el despliegue interno"));

    mvc.perform(asTeacher(post(path)).content(BODY))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.status").value(503))
        .andExpect(content().string(not(containsString("8000ms"))))
        .andExpect(content().string(not(containsString("despliegue interno"))));
  }

  private MockHttpServletRequestBuilder asTeacher(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "user")
        .header("X-User-Id", teacher.toString())
        .header("X-User-Roles", "PROFESSOR")
        .header("X-Organization-Id", TestOrganization.ID.toString())
        .header("X-Request-Id", "req-1")
        .contentType(MediaType.APPLICATION_JSON);
  }
}
