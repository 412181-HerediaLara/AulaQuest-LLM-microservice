package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorStoreAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagReindexService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Fase 4b: la key de embeddings del docente ata el índice del curso a su modelo. Activarla o
 * desactivarla cambia {@code ACTIVE_EMBEDDING_MODEL} y deja los fragmentos pendientes de reindexado,
 * que paga la key nueva. */
class PersonalKeyEmbeddingIT extends AbstractIntegrationIT {
  private static final String ORGANIZATION_MODEL = "fake:fake-embedding";
  private static final String PERSONAL_MODEL = "fake:fake-embedding-768";

  @Autowired RagReindexService reindex;
  @Autowired RagReindexStore store;
  @Autowired RagDocumentRepository documents;
  @Autowired PgVectorStoreAdapter vectorStore;

  private final UUID course = UUID.randomUUID();
  private final List<UUID> created = new ArrayList<>();

  @BeforeEach
  void ownTheCourseAndDrainTheQueue() {
    ownCourse(course);
    CURSOS_DEL_DOCENTE.add(course);
    CURSOS_CON_PROFESSOR.add(course);
    drain();
  }

  @AfterEach
  void cleanUp() {
    created.forEach(id -> jdbc.update("delete from llm.rag_documents where id = ?", id));
  }

  @Test
  void theCourseKeyIsTheIndexModelWhileItIsEnabledAndTheOrganizationOneWhenItIsNot() throws Exception {
    UUID doc = indexedDocument("uno", "dos");
    assertThat(activeModel(doc)).isEqualTo(ORGANIZATION_MODEL);
    assertThat(store.pendingByDocument(List.of(doc))).isEmpty();
    var teacher = UUID.randomUUID();
    String model = embeddingModel(teacher);

    call(teacher, put(path()).content(body(model)), 200);

    assertThat(activeModel(doc)).isEqualTo(PERSONAL_MODEL);
    assertThat(store.pendingByDocument(List.of(doc))).containsEntry(doc, 2);
    drain();
    assertThat(models(doc)).containsOnly(PERSONAL_MODEL);

    call(teacher, delete(path()), 204);

    assertThat(activeModel(doc)).isEqualTo(ORGANIZATION_MODEL);
    assertThat(store.pendingByDocument(List.of(doc))).containsEntry(doc, 2);
    drain();
    assertThat(models(doc)).containsOnly(ORGANIZATION_MODEL);
    assertThat(jdbc.queryForObject("select count(*) from llm.personal_key_course_activation where"
        + " course_cohort_id = ? and function = 'embedding' and not enabled", Integer.class, course)).isEqualTo(1);
  }

  @Test
  void theEstimateIsTheNumberOfActiveChunksOfTheCourseAndTheCurrentModel() throws Exception {
    indexedDocument("uno", "dos", "tres");
    UUID retired = indexedDocument("retirado");
    jdbc.update("update llm.rag_documents set active = false where id = ?", retired);
    var teacher = UUID.randomUUID();

    var estimate = call(teacher, get(path() + "/reindex-estimate"), 200);

    assertThat(estimate.path("chunks_to_reindex").asLong()).isEqualTo(3);
    assertThat(estimate.path("current_model").asText()).isEqualTo(ORGANIZATION_MODEL);
    assertThat(jdbc.queryForObject("select count(*) from llm.personal_key_course_activation where"
        + " course_cohort_id = ?", Integer.class, course)).isZero();
  }

  @Test
  void aCourseWithoutDocumentsEstimatesZero() throws Exception {
    var estimate = call(UUID.randomUUID(), get(path() + "/reindex-estimate"), 200);

    assertThat(estimate.path("chunks_to_reindex").asLong()).isZero();
  }

  @Test
  void anAdminOfAnotherOrganizationDoesNotSeeTheCourseEstimate() throws Exception {
    indexedDocument("uno");

    var response = mvc.perform(asHumanAdminOf(UUID.randomUUID(), get(path() + "/reindex-estimate")))
        .andReturn().getResponse();

    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(404);
  }

  @Test
  void aChatModelIsRejectedForTheEmbeddingUse() throws Exception {
    var teacher = UUID.randomUUID();
    String chat = register(teacher, credential(teacher), "fake-tutor-valid");

    var rejected = call(teacher, put(path()).content(body(chat)), 422);

    assertThat(rejected.path("code").asText()).isEqualTo("LLM_DEPLOYMENT_KIND_MISMATCH");
    assertThat(jdbc.queryForObject("select count(*) from llm.personal_key_course_activation where"
        + " course_cohort_id = ?", Integer.class, course)).isZero();
  }

  private UUID indexedDocument(String... contents) {
    UUID documentId = UUID.randomUUID();
    created.add(documentId);
    documents.save(new RagDocument(new RagDocument.Identity(documentId, course, OffsetDateTime.now()),
        new RagDocument.Metadata("apunte.pdf", 10, 1, contents.length, "p"),
        new RagDocument.Lifecycle(true)), "pdf".getBytes());
    List<DocumentChunk> chunks = new ArrayList<>();
    for (int i = 0; i < contents.length; i++) {
      chunks.add(DocumentChunk.nuevo(course, documentId, "apunte.pdf", i + 1, i, contents[i]));
    }
    vectorStore.indexChunks(documentId, chunks, null);
    jdbc.update("update llm.rag_chunks set embedding = ?, embedding_model = ? where document_id = ?",
        new com.pgvector.PGvector(new float[768]), ORGANIZATION_MODEL, documentId);
    return documentId;
  }

  private String activeModel(UUID documentId) {
    return jdbc.queryForObject("select " + PgVectorStoreAdapter.ACTIVE_EMBEDDING_MODEL
        + " from llm.rag_documents d where d.id = ?", String.class, documentId);
  }

  private List<String> models(UUID documentId) {
    return jdbc.queryForList("select embedding_model from llm.rag_chunks where document_id = ?",
        String.class, documentId);
  }

  private void drain() {
    while (reindex.reindexNextBatch() > 0) {
      continue;
    }
  }

  private String path() {
    return "/api/llm/courses/" + course + "/personal-keys/embedding";
  }

  private String embeddingModel(UUID teacher) throws Exception {
    return register(teacher, credential(teacher), "fake-embedding-768");
  }

  private String credential(UUID teacher) throws Exception {
    String key = call(teacher, post("/api/llm/me/provider-credentials")
        .content("{\"provider_key\":\"fake\",\"display_name\":\"Synthetic " + teacher
            + "\",\"configuration\":{},\"secrets\":{}}"), 200).path("id").asText();
    call(teacher, post("/api/llm/me/provider-credentials/" + key + "/connection-test"), 200);
    return key;
  }

  private String register(UUID teacher, String key, String modelId) throws Exception {
    return call(teacher, post("/api/llm/me/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"" + modelId + "\"}"), 200).path("id").asText();
  }

  private static String body(String deployment) {
    return "{\"model_deployment_id\":\"" + deployment + "\",\"accept_terms_version\":\"v2\"}";
  }

  private JsonNode call(UUID user, MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(request.header("X-Principal-Type", "user").header("X-User-Id", user)
        .header("X-User-Roles", "PROFESSOR").contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String content = response.getContentAsString();
    return content.isBlank() ? json.createObjectNode() : json.readTree(content);
  }
}
