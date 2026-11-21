package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookAccess;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookNoteController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookSummaryController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseAgentSettingsRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcAgentChat;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookLabelService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookNoteService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSummaryService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Resúmenes del cuaderno (V280) con Postgres real: un resumen del agente se
 * guarda como nota con el alfiler, una sola vez, solo por su dueño y solo si
 * es un resumen; la nota queda marcada como generada y sobrevive al mensaje. */
@DisplayName("Resúmenes del cuaderno del alumno")
class NotebookSummariesIT extends AbstractIntegrationIT {
  private static final OffsetDateTime T0 = OffsetDateTime.of(2026, 11, 17, 12, 0, 0, 0, ZoneOffset.UTC);
  private static final String SUMMARY = "## Microservicios\n\nUn microservicio es un servicio chico y autónomo"
      + " que se despliega por separado y se comunica con los demás por la red. Cada uno es dueño de sus"
      + " datos y se puede escalar sin tocar al resto.";

  @Autowired AgentChatService chat;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatAllowance allowance;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookKeyResolver keyResolver;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.service.IndividualBudgetService budgetService;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditQueryPort creditQueries;
  @Autowired NotebookConversationService conversations;
  @Autowired CourseAgentSettingsRepository settings;
  @Autowired CourseAiGuard guard;
  @Autowired GatewayBudget budget;
  @Autowired NotebookSourceService sources;
  @Autowired NotebookNoteService notes;
  @Autowired NotebookLabelService labels;
  @Autowired NotebookSummaryService summaries;
  @Autowired JdbcAgentChat chats;

  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    budget.restore(List.of());
    ownCourse(course);
    when(courses.require(eq(course), any())).thenAnswer(call -> call.getArgument(1));
    var notebook = new NotebookSettings(true, true, 10, 20L * 1024 * 1024);
    var access = new NotebookAccess(courses, new AgentEnablementService(settings, "all"), guard, notebook);
    mvc = MockMvcBuilders.standaloneSetup(
            new NotebookController(chat, access,
            new ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookStatusService(notebook, allowance,
                keyResolver, budgetService, creditQueries), sources, labels, conversations),
            new NotebookNoteController(access, notes, labels), new NotebookSummaryController(access, summaries))
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();
    signIn(student);
  }

  @AfterEach
  void cleanUp() {
    SecurityContextHolder.clearContext();
    sources.deleteCohort(course);
  }

  private static void signIn(UUID user) {
    var token = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(user.toString(), "req-it", null, Set.of(), Set.of("STUDENT")));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  private UUID answer(String text, String kind) {
    var cited = List.of(new AgentChatPort.Citation(UUID.randomUUID(), "arquitectura.pdf", 3, "extracto", "course"));
    var turn = chats.save(course, student, new AgentChatPort.NewTurn(UUID.randomUUID(), "pregunta", T0,
        new AgentChatPort.Answer(text, kind, cited, T0), "req-it", null));
    return turn.reply().id();
  }

  private String saveRoute(UUID messageId) {
    return "/api/llm/courses/" + course + "/agent/notebook/messages/" + messageId + "/save-as-note";
  }

  @Test
  void theMigrationAdmitsTheSummaryKindAndStillRejectsAnUnknownOne() {
    assertThat(jdbc.queryForObject("select pg_get_constraintdef(oid) from pg_constraint"
        + " where conname = 'agent_chat_messages_reply_kind_check'", String.class))
        .contains("summary").contains("material").contains("off_topic");
    assertThatThrownBy(() -> answer("x", "quiz")).isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void aSummaryIsSavedWithThePinAsAGeneratedMarkdownNoteWithItsSources() throws Exception {
    UUID message = answer(SUMMARY, "summary");

    String id = json.readTree(mvc.perform(post(saveRoute(message)))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.origin").value("own")).andExpect(jsonPath("$.kind").value("note"))
            .andExpect(jsonPath("$.state").value("queued")).andExpect(jsonPath("$.name").value("Microservicios"))
            .andExpect(jsonPath("$.generated").value(true))
            .andReturn().getResponse().getContentAsString()).get("id").asText();

    mvc.perform(get("/api/llm/courses/" + course + "/agent/notebook/sources/notes/" + id))
        .andExpect(status().isOk()).andExpect(jsonPath("$.format").value("md"))
        .andExpect(jsonPath("$.content").value(SUMMARY + "\n\n---\nFuentes: arquitectura.pdf (p. 3)"));
    mvc.perform(get("/api/llm/courses/" + course + "/agent/notebook/sources"))
        .andExpect(jsonPath("$.items[?(@.id=='" + id + "')].generated").value(true));
  }

  @Test
  void twoSimultaneousSavesOfTheSameSummaryCreateOneNoteAndBothGetIt() throws Exception {
    UUID message = answer(SUMMARY, "summary");
    var caller = CallerIdentity.ofUser(student, "req-it", null);
    var start = new CountDownLatch(1);
    var pool = Executors.newFixedThreadPool(2);
    try {
      List<Future<UUID>> saves = new ArrayList<>();
      for (int i = 0; i < 2; i++) {
        saves.add(pool.submit(() -> {
          signIn(student);
          // La organización se fija por hilo: el hilo del test no se la presta a los del pool.
          try (var ignored = organizationScope.bindOrganization(TestOrganization.ID)) {
            start.await();
            return summaries.saveAsNote(course, caller, message, null).id();
          } finally {
            SecurityContextHolder.clearContext();
          }
        }));
      }
      start.countDown();
      assertThat(saves.get(1).get(30, TimeUnit.SECONDS)).isEqualTo(saves.get(0).get(30, TimeUnit.SECONDS));
    } finally {
      pool.shutdownNow();
    }

    assertThat(jdbc.queryForObject("select count(*) from llm.notebook_sources where generated_from_message_id = ?",
        Integer.class, message)).isEqualTo(1);
  }

  @Test
  void savingTheSameSummaryTwiceReturnsTheSameNote() throws Exception {
    UUID message = answer(SUMMARY, "summary");

    String first = mvc.perform(post(saveRoute(message)).contentType("application/json")
        .content("{\"title\":\"Mi resumen\"}")).andReturn().getResponse().getContentAsString();
    String second = mvc.perform(post(saveRoute(message))).andReturn().getResponse().getContentAsString();

    assertThat(json.readTree(second).get("id")).isEqualTo(json.readTree(first).get("id"));
    assertThat(json.readTree(first).get("name").asText()).isEqualTo("Mi resumen");
    assertThat(jdbc.queryForObject("select count(*) from llm.notebook_sources where generated_from_message_id = ?",
        Integer.class, message)).isEqualTo(1);
  }

  @Test
  void onlyASummaryOfTheStudentCanBeSaved() throws Exception {
    UUID material = answer(SUMMARY, "material");
    UUID summary = answer(SUMMARY, "summary");

    mvc.perform(post(saveRoute(material))).andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_SOURCE_NOT_FOUND"));
    mvc.perform(post(saveRoute(UUID.randomUUID()))).andExpect(status().isNotFound());
    UUID other = UUID.randomUUID();
    when(courses.require(eq(course), any())).thenAnswer(call -> call.getArgument(1));
    signIn(other);
    mvc.perform(post(saveRoute(summary))).andExpect(status().isNotFound());
  }

  @Test
  void theNoteOutlivesItsMessageAndOnlyForgetsWhereItCameFrom() throws Exception {
    UUID message = answer(SUMMARY, "summary");
    String id = json.readTree(mvc.perform(post(saveRoute(message))).andReturn().getResponse()
        .getContentAsString()).get("id").asText();

    jdbc.update("delete from llm.agent_chat_messages where id = ?", message);

    mvc.perform(get("/api/llm/courses/" + course + "/agent/notebook/sources"))
        .andExpect(jsonPath("$.items[?(@.id=='" + id + "')].generated").value(false));
  }

  @Test
  void aSummaryTooShortForANoteIsRejectedLikeAnyNote() throws Exception {
    UUID message = answer("## Corto\nMuy corto.", "summary");

    mvc.perform(post(saveRoute(message))).andExpect(status().isUnprocessableEntity());
  }
}
