package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookAccess;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookNoteController;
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
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookNoteService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.NotebookIngestionWorker;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Notas propias del cuaderno de punta a punta con Postgres real (V273): se
 * escriben, el worker las lee, se reabren, se corrigen sin dejar nada de la
 * versión anterior, son privadas de cada alumno y se borran con su texto. */
@DisplayName("Notas propias del cuaderno del alumno")
class NotebookNotesIT extends AbstractIntegrationIT {
  private static final String TEXT = "Una pila es una estructura de datos LIFO: el último en entrar es el primero en salir. "
      .repeat(5);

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
  @Autowired NotebookNoteService notes;
  @Autowired NotebookLabelService labels;
  @Autowired NotebookIngestionQueuePort queue;
  @Autowired DocumentExtractionPort documents;
  @Autowired TextChunker chunker;
  @Autowired EmbeddingInvocationService embeddings;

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
            new NotebookSourceController(access, sources, labels), new NotebookNoteController(access, notes, labels))
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();
    worker = new NotebookIngestionWorker(queue, documents,
        new NotebookIngestionWorker.Extractors(mock(ObjectProvider.class), mock(ObjectProvider.class),
            new ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.HtmlDocumentExtractionAdapter()),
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

  private String sourcesPath() {
    return "/api/llm/courses/" + course + "/agent/notebook/sources";
  }

  private String notesPath() {
    return sourcesPath() + "/notes";
  }

  private static String body(String title, String content, String format) {
    return "{\"title\":\"" + title + "\",\"content\":\"" + content + "\",\"format\":\"" + format + "\"}";
  }

  private JsonNode write(String title, String content, String format) throws Exception {
    return json.readTree(mvc.perform(post(notesPath()).contentType("application/json")
            .content(body(title, content, format)))
        .andExpect(status().isAccepted()).andExpect(jsonPath("$.origin").value("own"))
        .andExpect(jsonPath("$.kind").value("note")).andExpect(jsonPath("$.state").value("queued"))
        .andReturn().getResponse().getContentAsString());
  }

  private int count(String table, UUID sourceId) {
    String column = table.endsWith("sources") ? "id" : "source_id";
    return jdbc.queryForObject("select count(*) from llm." + table + " where " + column + " = ?", Integer.class,
        sourceId);
  }

  @Test
  void theMigrationAdmitsTheNoteKindAndStillRejectsAnyOtherKind() {
    assertThat(jdbc.queryForObject("select pg_get_constraintdef(oid) from pg_constraint"
        + " where conname = 'notebook_sources_kind_check'", String.class))
        .contains("NOTE").contains("FILE").contains("LINK").contains("VIDEO");
  }

  @Test
  void aNoteIsQueuedReadByTheWorkerAndReopenedWithItsTextExactlyAsWritten() throws Exception {
    UUID id = UUID.fromString(write("Mis pilas", TEXT, "md").get("id").asText());
    assertThat(count("notebook_note_texts", id)).isEqualTo(1);

    assertThat(worker.processNext()).isTrue();

    mvc.perform(get(notesPath() + "/" + id)).andExpect(status().isOk())
        .andExpect(jsonPath("$.state").value("ready")).andExpect(jsonPath("$.title").value("Mis pilas"))
        .andExpect(jsonPath("$.format").value("md")).andExpect(jsonPath("$.content").value(TEXT));
    assertThat(count("notebook_source_chunks", id)).isPositive();
    assertThat(count("notebook_source_uploads", id)).isZero();
    mvc.perform(get(sourcesPath())).andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.kind=='note')].state").value("ready"));
  }

  @Test
  void theSameTextTwiceIsTheSameNote() throws Exception {
    String first = write("Una", TEXT, "txt").get("id").asText();
    String second = write("Otra", TEXT, "md").get("id").asText();

    assertThat(second).isEqualTo(first);
  }

  @Test
  void anHtmlNoteIsReadAsTextAndTooShortOrUnknownOnesAreRejected() throws Exception {
    UUID id = UUID.fromString(write("En html", "<h1>Pilas</h1><p>" + TEXT + "</p>", "html").get("id").asText());
    worker.processNext();
    mvc.perform(get(notesPath() + "/" + id)).andExpect(jsonPath("$.state").value("ready"))
        .andExpect(jsonPath("$.format").value("html"));

    mvc.perform(post(notesPath()).contentType("application/json").content(body("Corta", "muy corta", "txt")))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_UNSUPPORTED_SOURCE"));
    mvc.perform(post(notesPath()).contentType("application/json").content(body("Rara", TEXT, "pdf")))
        .andExpect(status().isUnprocessableEntity());
    mvc.perform(post(notesPath()).contentType("application/json").content(body("", TEXT, "txt")))
        .andExpect(status().isBadRequest());
    mvc.perform(post(notesPath()).contentType("application/json").content(body("Larga", "a".repeat(100_001), "txt")))
        .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_FILE_TOO_LARGE"));
  }

  @Test
  void editingReplacesTheTextDropsEveryOldFragmentAndQueuesTheNoteAgain() throws Exception {
    UUID id = UUID.fromString(write("Pilas", TEXT, "txt").get("id").asText());
    worker.processNext();
    int oldChunks = count("notebook_source_chunks", id);
    assertThat(oldChunks).isPositive();
    String edited = "Una cola es una estructura FIFO: el primero en entrar es el primero en salir. ".repeat(5);

    mvc.perform(put(notesPath() + "/" + id).contentType("application/json").content(body("Colas", edited, "md")))
        .andExpect(status().isAccepted()).andExpect(jsonPath("$.state").value("queued"))
        .andExpect(jsonPath("$.name").value("Colas"));

    assertThat(count("notebook_source_chunks", id)).isZero();
    mvc.perform(get(notesPath() + "/" + id)).andExpect(jsonPath("$.content").value(edited))
        .andExpect(jsonPath("$.format").value("md")).andExpect(jsonPath("$.state").value("queued"));
    worker.processNext();
    mvc.perform(get(notesPath() + "/" + id)).andExpect(jsonPath("$.state").value("ready"));
    assertThat(jdbc.queryForList("select content from llm.notebook_source_chunks where source_id = ?", String.class, id))
        .isNotEmpty().allSatisfy(chunk -> assertThat(chunk).contains("cola").doesNotContain("pila"));
  }

  @Test
  void anEditWhileTheWorkerIsReadingTheOldVersionLeavesNothingOfItBehind() throws Exception {
    UUID id = UUID.fromString(write("Pilas", TEXT, "txt").get("id").asText());
    // El worker toma la nota con la versión vieja...
    var claim = queue.claimNext(java.time.Duration.ofMinutes(10)).orElseThrow();
    assertThat(new String(claim.bytes(), java.nio.charset.StandardCharsets.UTF_8)).isEqualTo(TEXT);
    String edited = "Una cola es una estructura FIFO: el primero en entrar es el primero en salir. ".repeat(5);

    // ...el alumno la corrige antes de que termine...
    mvc.perform(put(notesPath() + "/" + id).contentType("application/json").content(body("Colas", edited, "txt")))
        .andExpect(status().isAccepted());

    // ...y cuando termina con la versión vieja, su resultado se descarta.
    var oldRows = List.of(new NotebookIngestionQueuePort.ChunkRow(1, 0, "texto viejo", new float[768]));
    assertThat(queue.complete(id, claim.token(), oldRows, "modelo")).isFalse();
    assertThat(count("notebook_source_chunks", id)).isZero();

    worker.processNext();
    assertThat(jdbc.queryForList("select content from llm.notebook_source_chunks where source_id = ?", String.class, id))
        .isNotEmpty().allSatisfy(chunk -> assertThat(chunk).contains("cola"));
  }

  @Test
  void savingTheSameNoteAgainOrOnlyRenamingItKeepsItsFragments() throws Exception {
    UUID id = UUID.fromString(write("Pilas", TEXT, "txt").get("id").asText());
    worker.processNext();
    int chunks = count("notebook_source_chunks", id);

    mvc.perform(put(notesPath() + "/" + id).contentType("application/json").content(body("Pilas LIFO", TEXT, "txt")))
        .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("ready"))
        .andExpect(jsonPath("$.name").value("Pilas LIFO"));

    assertThat(count("notebook_source_chunks", id)).isEqualTo(chunks);
  }

  @Test
  void editingANoteIntoTheTextOfAnotherSourceIsRejectedAndChangesNothing() throws Exception {
    UUID first = UUID.fromString(write("Una", TEXT, "txt").get("id").asText());
    String otherText = TEXT + " Otra nota.";
    write("Otra", otherText, "txt");

    mvc.perform(put(notesPath() + "/" + first).contentType("application/json").content(body("Una", otherText, "txt")))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_UNSUPPORTED_SOURCE"));

    mvc.perform(get(notesPath() + "/" + first)).andExpect(jsonPath("$.content").value(TEXT));
  }

  @Test
  void aNoteIsPrivateToItsStudentForReadingEditingAndDeleting() throws Exception {
    String id = write("Privada", TEXT, "md").get("id").asText();
    worker.processNext();

    signIn(other);
    mvc.perform(get(notesPath() + "/" + id)).andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_SOURCE_NOT_FOUND"));
    mvc.perform(put(notesPath() + "/" + id).contentType("application/json")
        .content(body("Robada", TEXT + " cambio", "md"))).andExpect(status().isNotFound());
    mvc.perform(delete(sourcesPath() + "/" + id)).andExpect(status().isNotFound());
    mvc.perform(get(sourcesPath())).andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.origin=='own')]").isEmpty());

    signIn(student);
    mvc.perform(get(notesPath() + "/" + id)).andExpect(jsonPath("$.content").value(TEXT));
  }

  @Test
  void aFileIsNotANoteAndCannotBeOpenedAsOne() throws Exception {
    var file = new org.springframework.mock.web.MockMultipartFile("file", "pilas.txt", "text/plain",
        TEXT.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    String id = json.readTree(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
            .multipart(sourcesPath() + "/files").file(file)).andExpect(status().isAccepted())
        .andReturn().getResponse().getContentAsString()).get("id").asText();

    mvc.perform(get(notesPath() + "/" + id)).andExpect(status().isNotFound());
    mvc.perform(put(notesPath() + "/" + id).contentType("application/json").content(body("x", TEXT + "!", "txt")))
        .andExpect(status().isNotFound());
  }

  @Test
  void deletingANoteTakesItsTextFragmentsAndLabelsAndArchivingTheCourseDeletesEveryonesNotes() throws Exception {
    UUID id = UUID.fromString(write("Pilas", TEXT, "txt").get("id").asText());
    worker.processNext();
    String labelsPath = "/api/llm/courses/" + course + "/agent/notebook/labels";
    String label = json.readTree(mvc.perform(post(labelsPath).contentType("application/json")
            .content("{\"name\":\"parcial\"}")).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString()).get("id").asText();
    mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(sourcesPath() + "/" + id)
        .contentType("application/json").content("{\"label_ids\":[\"" + label + "\"]}")).andExpect(status().isOk());
    signIn(other);
    write("Ajena", TEXT + " ajena", "txt");
    signIn(student);

    mvc.perform(delete(sourcesPath() + "/" + id)).andExpect(status().isNoContent());

    assertThat(count("notebook_sources", id)).isZero();
    assertThat(count("notebook_note_texts", id)).isZero();
    assertThat(count("notebook_source_chunks", id)).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.notebook_source_labels where source_id = ?",
        Integer.class, id)).isZero();
    assertThat(sources.deleteCohort(course)).isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.notebook_note_texts t join llm.notebook_sources s"
        + " on s.id = t.source_id where s.course_cohort_id = ?", Integer.class, course)).isZero();
  }

  @Test
  void deletingANoteWhileTheWorkerIsReadingItLeavesNothingBehind() throws Exception {
    UUID id = UUID.fromString(write("Pilas", TEXT, "txt").get("id").asText());
    var claim = queue.claimNext(java.time.Duration.ofMinutes(10)).orElseThrow();

    mvc.perform(delete(sourcesPath() + "/" + id)).andExpect(status().isNoContent());

    var rows = List.of(new NotebookIngestionQueuePort.ChunkRow(1, 0, "texto", new float[768]));
    assertThat(queue.complete(id, claim.token(), rows, "modelo")).isFalse();
    assertThat(count("notebook_source_chunks", id)).isZero();
    assertThat(count("notebook_note_texts", id)).isZero();
  }

  @Test
  void aNoteCountsTowardsTheLimitOfOwnSources() throws Exception {
    for (int i = 0; i < 10; i++) {
      write("n" + i, TEXT + i, "txt");
    }

    mvc.perform(post(notesPath()).contentType("application/json").content(body("once", TEXT + "once", "txt")))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LLM_NOTEBOOK_SOURCE_LIMIT_REACHED"));
  }
}
