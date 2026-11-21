package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentChatController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseAgentSettingsRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Chat 1 a 1 del agente de punta a punta con Postgres real (V212) y el modelo
 * fake: responde y guarda el turno, un reintento
 * con la misma clave devuelve lo mismo, y los cortes salen como problemas
 * RFC 7807 (400, 403, 409, 422 y 429). Cursos no está levantado: el alumno
 * queda sin material, el agente contesta igual sin fuentes elegidas y no
 * arranca con ellas. */
@DisplayName("Chat 1 a 1 del agente del curso")
class AgentChatHttpIT extends AbstractIntegrationIT {
  @Autowired AgentChatService chat;
  @Autowired CourseAgentSettingsRepository settings;
  @Autowired CourseAiGuard guard;
  @Autowired InteractionUsagePort usage;
  @Autowired NotebookCourseSettingsService courseSettings;
  @Autowired GatewayBudget budget;
  @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
  ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatPolicy keys;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookConversationService conversations;

  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private MockMvc mvc;

  @BeforeEach
  void controller() {
    // GatewayBudgetRestorer carga el gasto real del día desde ai_call_log al
    // arrancar el contexto, y esa tabla la comparten todas las IT del fork:
    // se ponen los contadores en cero para que el presupuesto de TUTOR no
    // llegue agotado por las clases que corrieron antes, sea cual sea el orden.
    budget.restore(List.of());
    ownCourse(course);
    when(courses.require(eq(course), any())).thenAnswer(call -> call.getArgument(1));
    mvc = MockMvcBuilders.standaloneSetup(new AgentChatController(
            chat, courses, new AgentEnablementService(settings, "all"), guard, true, conversations))
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();
    var token = UsernamePasswordAuthenticationToken.authenticated(student.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(student.toString(), "req-it", null, Set.of(), Set.of("STUDENT")));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @AfterEach
  void signOut() {
    SecurityContextHolder.clearContext();
  }

  private ResultActions ask(String text, UUID key) throws Exception {
    var request = post("/api/llm/courses/" + course + "/agent/chat/messages")
        .contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("text", text)));
    if (key != null) {
      request.header("Idempotency-Key", key.toString());
    }
    return mvc.perform(request);
  }

  @Test
  void agentPolicyCutsBeforeQuotaAndModel() throws Exception {
    jdbc.update("insert into llm.course_function_policy (organization_id, course_cohort_id, function, mode)"
        + " values (?, ?, 'agent', 'OFF')", TestOrganization.ID, course);
    int remaining = chat.remainingQuestions(course, student);
    int calls = budget.snapshot(ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.AGENT).calls();
    ask("Hola", UUID.randomUUID()).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_OFF"));
    assertThat(chat.remainingQuestions(course, student)).isEqualTo(remaining);
    assertThat(budget.snapshot(ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.AGENT).calls()).isEqualTo(calls);
  }

  @Test
  void teacherKeyOnlyWithoutKeyStopsBeforeQuotaAndModel() throws Exception {
    jdbc.update("insert into llm.course_function_policy (organization_id, course_cohort_id, function, mode)"
        + " values (?, ?, 'agent', 'TEACHER_KEY_ONLY')", TestOrganization.ID, course);
    int remaining = chat.remainingQuestions(course, student);
    int calls = budget.snapshot(ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.AGENT).calls();
    ask("Hola", UUID.randomUUID()).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_REQUIRES_TEACHER_KEY"));
    assertThat(chat.remainingQuestions(course, student)).isEqualTo(remaining);
    assertThat(budget.snapshot(ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.AGENT).calls()).isEqualTo(calls);
  }

  @Test
  void theStudentAsksAndTheTurnIsSavedOnceInTheirHistory() throws Exception {
    UUID key = UUID.randomUUID();
    String first = ask("¿Qué es una pila?", key)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.question.role").value("student"))
        .andExpect(jsonPath("$.question.text").value("¿Qué es una pila?"))
        .andExpect(jsonPath("$.reply.role").value("agent"))
        .andExpect(jsonPath("$.reply.created_at").exists())
        .andReturn().getResponse().getContentAsString();

    String retried = ask("¿Qué es una pila?", key).andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();

    assertThat(json.readTree(retried).at("/reply/id")).isEqualTo(json.readTree(first).at("/reply/id"));
    mvc.perform(get("/api/llm/courses/" + course + "/agent/chat"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.available").value(true))
        // 40 de llm.agent.chat.daily-quota, menos la pregunta (el reintento no gasta).
        .andExpect(jsonPath("$.remaining_questions").value(39))
        .andExpect(jsonPath("$.messages.length()").value(2))
        .andExpect(jsonPath("$.messages[0].role").value("student"))
        .andExpect(jsonPath("$.messages[1].role").value("agent"));
  }

  private void noSourcesAndNothingCharged(List<UUID> chosen) throws Exception {
    mvc.perform(post("/api/llm/courses/" + course + "/agent/chat/messages")
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("text", "¿Qué es una pila?", "document_ids", chosen))))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_AGENT_CHAT_NO_SOURCES"));
    mvc.perform(get("/api/llm/courses/" + course + "/agent/chat"))
        .andExpect(jsonPath("$.remaining_questions").value(40))
        .andExpect(jsonPath("$.messages.length()").value(0));
  }

  @Test
  void withoutAChosenSourceTheAgentDoesNotStartAndNothingIsCharged() throws Exception {
    mvc.perform(get("/api/llm/courses/" + course + "/agent/chat/materials"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(0));

    noSourcesAndNothingCharged(List.of());
  }

  // Cada test es otro alumno: dos preguntas seguidas del mismo las corta el
  // guardarraíl de frecuencia.
  @Test
  void aChosenSourceThatIsNoLongerAvailableIsLikeChoosingNone() throws Exception {
    noSourcesAndNothingCharged(List.of(UUID.randomUUID()));
  }

  @Test
  void aBlankOrTooLongQuestionIsA400() throws Exception {
    ask("   ", null).andExpect(status().isBadRequest());
    ask("x".repeat(2001), null).andExpect(status().isBadRequest());
  }

  @Test
  void someoneWhoIsNotAnActiveStudentGetsA403() throws Exception {
    when(courses.require(eq(course), any()))
        .thenThrow(LlmErrorCode.LLM_STUDENT_NOT_ACTIVE.exception("no es alumno"));

    ask("hola", null).andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("LLM_STUDENT_NOT_ACTIVE"));
  }

  @Test
  void aCourseWithTheAgentOffOrWithoutAiGetsA409() throws Exception {
    settings.save(course, false, "docente");
    ask("hola", null).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_AGENT_CHAT_UNAVAILABLE"));
    mvc.perform(get("/api/llm/courses/" + course + "/agent/chat/materials")).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_AGENT_CHAT_UNAVAILABLE"));

    settings.save(course, true, "docente");
    when(modes.modeOf(course)).thenReturn(CourseAiMode.NO_AI);
    ask("hola", null).andExpect(status().isConflict());
  }

  @Test
  void aStudentWithoutInteractionsLeftGetsA429WithRetryAfterAndWhenTheyReset() throws Exception {
    // El docente fija una interacción por día; la base guarda la que ya usó.
    org.mockito.Mockito.doReturn(true).when(keys).personalFirst(course);
    courseSettings.update(course, new NotebookCourseSettingsService.Change(null, null, 1, null), UUID.randomUUID());
    usage.consume(new InteractionUsagePort.Slot(course, student, "DAILY",
        java.time.LocalDate.now(java.time.ZoneId.of("America/Argentina/Cordoba")), InteractionUsagePort.Lane.COURSE), 1);

    ask("hola", null).andExpect(status().isTooManyRequests())
        .andExpect(header().exists("Retry-After"))
        .andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_INTERACTION_LIMIT_REACHED"))
        .andExpect(jsonPath("$.params.limit").value(1))
        .andExpect(jsonPath("$.params.period").value("DAILY"))
        .andExpect(jsonPath("$.params.resets_at").exists());
    courseSettings.reset(course);
  }
}
