package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookAccess;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookSourceController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseAgentSettingsRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookIngestionQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookLabelService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.NotebookIngestionWorker;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Fuentes propias del cuaderno de punta a punta con Postgres real (V271):
 * se suman, el worker las lee, el alumno ve su estado y un motivo claro si
 * fallan, son privadas de cada alumno y se borran con el curso. */
@DisplayName("Fuentes propias del cuaderno del alumno")
class NotebookSourcesIT extends AbstractIntegrationIT {
  private static final String TEXT = "Una pila es una estructura de datos LIFO: el último en entrar es el primero en salir. ".repeat(20);

  @Autowired AgentChatService chat;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatAllowance allowance;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookKeyResolver keyResolver;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.service.IndividualBudgetService budgetService;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditQueryPort creditQueries;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookConversationService conversations;
  @Autowired CourseAgentSettingsRepository settings;
  @Autowired CourseAiGuard guard;
  @Autowired GatewayBudget budget;
  @Autowired NotebookSourceService sources;
  @Autowired NotebookLabelService labels;
  @Autowired NotebookIngestionQueuePort queue;
  @Autowired DocumentExtractionPort documents;
  @Autowired TextChunker chunker;
  @Autowired EmbeddingInvocationService embeddings;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceTextService texts;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceOriginalService originals;

  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID other = UUID.randomUUID();
  private MockMvc mvc;
  private NotebookIngestionWorker worker;

  @SuppressWarnings("unchecked")
  @BeforeEach
  void setUp() {
    budget.restore(List.of());
    ownCourse(course);
    when(courses.require(eq(course), any())).thenAnswer(call -> call.getArgument(1));
    var notebook = new NotebookSettings(true, true, 10, 20L * 1024 * 1024);
    var access = new NotebookAccess(courses, new AgentEnablementService(settings, "all"), guard, notebook);
    mvc = MockMvcBuilders.standaloneSetup(new NotebookController(chat, access,
            new ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookStatusService(notebook, allowance,
                keyResolver, budgetService, creditQueries), sources, labels, conversations),
            new NotebookSourceController(access, sources, labels),
            new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookSourceTextController(access, texts),
            new ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookSourceFileController(access, originals))
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();
    worker = new NotebookIngestionWorker(queue, documents,
        new NotebookIngestionWorker.Extractors(mock(ObjectProvider.class), mock(ObjectProvider.class)),
        chunker, embeddings, new ar.edu.utn.frc.tup.piv.llm.support.FixedOrganizationScope());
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

  private String base() {
    return "/api/llm/courses/" + course + "/agent/notebook/sources";
  }

  private JsonNode upload(String name, String text) throws Exception {
    var file = new MockMultipartFile("file", name, "text/plain", text.getBytes(StandardCharsets.UTF_8));
    return json.readTree(mvc.perform(multipart(base() + "/files").file(file)).andExpect(status().isAccepted())
        .andExpect(jsonPath("$.origin").value("own")).andExpect(jsonPath("$.state").value("queued"))
        .andReturn().getResponse().getContentAsString());
  }

  private int count(String table, UUID sourceId) {
    String column = table.endsWith("sources") ? "id" : "source_id";
    return jdbc.queryForObject("select count(*) from llm." + table + " where " + column + " = ?", Integer.class,
        sourceId);
  }

  @Test
  void aFileIsQueuedReadByTheWorkerAndLeftReadyKeepingItsOriginal() throws Exception {
    UUID id = UUID.fromString(upload("pilas.txt", TEXT).get("id").asText());
    assertThat(count("notebook_source_uploads", id)).isEqualTo(1);

    assertThat(worker.processNext()).isTrue();

    mvc.perform(get(base() + "/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("ready"))
        .andExpect(jsonPath("$.name").value("pilas.txt")).andExpect(jsonPath("$.has_original").value(true));
    assertThat(count("notebook_source_chunks", id)).isPositive();
    // Desde 2026-11-22 el original queda para la vista previa mientras exista la fuente.
    assertThat(count("notebook_source_uploads", id)).isEqualTo(1);
    mvc.perform(get("/api/llm/courses/" + course + "/agent/notebook/sources")).andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.origin=='own')].state").value("ready"))
        .andExpect(jsonPath("$.items[?(@.origin=='own')].has_original").value(true));
    // Un texto no es un PDF: se descarga, tal cual, sin caché compartida.
    var file = mvc.perform(get(base() + "/" + id + "/file")).andExpect(status().isOk())
        .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
        .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("pilas.txt")))
        .andExpect(header().string("X-Content-Type-Options", "nosniff"))
        .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.allOf(
            org.hamcrest.Matchers.containsString("no-store"), org.hamcrest.Matchers.containsString("private"))))
        .andReturn().getResponse();
    assertThat(file.getContentAsByteArray()).isEqualTo(TEXT.getBytes(StandardCharsets.UTF_8));
    assertThat(file.getContentType()).startsWith("text/plain");
  }

  @Test
  void theOwnerReadsTheTextOfAFileOnceReadAndNobodyElseCan() throws Exception {
    String id = upload("pilas.txt", TEXT).get("id").asText();
    mvc.perform(get(base() + "/" + id + "/text")).andExpect(status().isOk())
        .andExpect(jsonPath("$.state").value("queued")).andExpect(jsonPath("$.pages").isEmpty());

    worker.processNext();

    mvc.perform(get(base() + "/" + id + "/text")).andExpect(status().isOk())
        .andExpect(jsonPath("$.kind").value("file")).andExpect(jsonPath("$.state").value("ready"))
        .andExpect(jsonPath("$.pages.length()").value(1))
        .andExpect(jsonPath("$.pages[0].text").value(TEXT.strip()));
    signIn(other);
    mvc.perform(get(base() + "/" + id + "/text")).andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_SOURCE_NOT_FOUND"));
  }

  @Test
  void theSameFileTwiceIsTheSameSourceAndRenamingWorks() throws Exception {
    String first = upload("pilas.txt", TEXT).get("id").asText();
    String second = upload("copia.txt", TEXT).get("id").asText();

    assertThat(second).isEqualTo(first);
    mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(base() + "/" + first)
            .contentType("application/json").content("{\"name\":\"Mis pilas\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Mis pilas"));
  }

  @Test
  void aFileWithAlmostNoTextFailsWithAPlainReasonThatCannotBeRetried() throws Exception {
    String id = upload("vacio.txt", "casi nada").get("id").asText();

    worker.processNext();

    mvc.perform(get(base() + "/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("failed"))
        .andExpect(jsonPath("$.failure.message").value(org.hamcrest.Matchers.containsString("texto legible")))
        .andExpect(jsonPath("$.failure.retryable").value(false));
    mvc.perform(post(base() + "/" + id + "/retry")).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_SOURCE_NOT_RETRYABLE"));
    // Un fallo definitivo no se puede ver ni reintentar: el original se borra.
    assertThat(count("notebook_source_uploads", UUID.fromString(id))).isZero();
    mvc.perform(get(base() + "/" + id)).andExpect(jsonPath("$.has_original").value(false));
    mvc.perform(get(base() + "/" + id + "/file")).andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_SOURCE_NOT_FOUND"));
  }

  @Test
  void aSourceIsPrivateToItsStudentAndOthersGetANotFound() throws Exception {
    String id = upload("pilas.txt", TEXT).get("id").asText();
    worker.processNext();

    signIn(other);
    mvc.perform(get(base() + "/" + id)).andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_SOURCE_NOT_FOUND"));
    mvc.perform(delete(base() + "/" + id)).andExpect(status().isNotFound());
    mvc.perform(get(base() + "/" + id + "/file")).andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_SOURCE_NOT_FOUND"));
    mvc.perform(get("/api/llm/courses/" + course + "/agent/notebook/sources")).andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.origin=='own')]").isEmpty());
  }

  @Test
  void deletingASourceTakesItsFragmentsAndArchivingTheCourseDeletesEveryonesSources() throws Exception {
    UUID id = UUID.fromString(upload("pilas.txt", TEXT).get("id").asText());
    worker.processNext();
    signIn(other);
    upload("otro.txt", TEXT + " distinto");
    signIn(student);

    mvc.perform(delete(base() + "/" + id)).andExpect(status().isNoContent());
    assertThat(count("notebook_sources", id)).isZero();
    assertThat(count("notebook_source_chunks", id)).isZero();
    // El original se va con la fuente (ON DELETE CASCADE).
    assertThat(count("notebook_source_uploads", id)).isZero();
    mvc.perform(get(base() + "/" + id + "/file")).andExpect(status().isNotFound());

    assertThat(jdbc.queryForObject("select count(*) from llm.notebook_source_uploads u join llm.notebook_sources s"
        + " on s.id = u.source_id where s.course_cohort_id = ?", Integer.class, course)).isEqualTo(1);
    assertThat(sources.deleteCohort(course)).isEqualTo(1);
    assertThat(sources.deleteCohort(course)).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.notebook_source_uploads u join llm.notebook_sources s"
        + " on s.id = u.source_id where s.course_cohort_id = ?", Integer.class, course)).isZero();
  }

  @Test
  void aLabelIsCreatedAssignedListedAndDeleted() throws Exception {
    String id = upload("pilas.txt", TEXT).get("id").asText();
    worker.processNext();
    String labels = "/api/llm/courses/" + course + "/agent/notebook/labels";

    String created = mvc.perform(post(labels).contentType("application/json")
            .content("{\"name\":\"parcial\",\"color\":\"#f00\"}"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.name").value("parcial"))
        .andReturn().getResponse().getContentAsString();
    String labelId = json.readTree(created).get("id").asText();

    mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(base() + "/" + id)
            .contentType("application/json").content("{\"label_ids\":[\"" + labelId + "\"]}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.labels[0]").value("parcial"));
    mvc.perform(get(base() + "/" + id)).andExpect(status().isOk())
        .andExpect(jsonPath("$.labels[0]").value("parcial"));
    mvc.perform(get(base())).andExpect(status().isOk())
        .andExpect(jsonPath("$.labels[0].name").value("parcial"));

    mvc.perform(delete(labels + "/" + labelId)).andExpect(status().isNoContent());
    mvc.perform(get(base() + "/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.labels").isEmpty());
  }

  @Test
  void aLabelOfAnotherStudentIsNotVisibleNorAssignable() throws Exception {
    String id = upload("pilas.txt", TEXT).get("id").asText();
    worker.processNext();
    String labels = "/api/llm/courses/" + course + "/agent/notebook/labels";
    String created = mvc.perform(post(labels).contentType("application/json")
            .content("{\"name\":\"privada\"}"))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    String labelId = json.readTree(created).get("id").asText();

    signIn(other);
    mvc.perform(get(labels)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(base() + "/" + id)
            .contentType("application/json").content("{\"label_ids\":[\"" + labelId + "\"]}"))
        .andExpect(status().isNotFound());
  }

  @Test
  void aStudentCannotKeepMoreThanTheLimitOfLinksAndNotes() throws Exception {
    try (var publicUrls = mockStatic(OutboundUrlGuard.class)) {
      publicUrls.when(() -> OutboundUrlGuard.requirePublicHttpUrl(anyString()))
          .thenAnswer(call -> URI.create(call.getArgument(0)));
      for (int i = 0; i < 10; i++) {
        mvc.perform(post(base() + "/links").contentType("application/json")
                .content("{\"url\":\"https://example.com/pagina-" + i + "\"}"))
            .andExpect(status().isAccepted());
      }

      mvc.perform(post(base() + "/links").contentType("application/json")
              .content("{\"url\":\"https://example.com/pagina-once\"}"))
          .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_SOURCE_LIMIT_REACHED"));
    }
  }

  @Test
  void aStudentCannotKeepMoreFilesThanTheFileLimitOfTheCourse() throws Exception {
    for (int i = 0; i < 10; i++) {
      upload("f" + i + ".txt", TEXT + i);
    }

    mvc.perform(multipart(base() + "/files").file(new MockMultipartFile("file", "once.txt", "text/plain",
            (TEXT + "once").getBytes(StandardCharsets.UTF_8))))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_FILE_LIMIT_REACHED"));
  }
}
