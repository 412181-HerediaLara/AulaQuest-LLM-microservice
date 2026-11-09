package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Aceptación de la US #3978 (LLM-EP09-H06) — “Activar una nueva versión del material sin mezclar
 * resultados”. E2E contra Postgres + pgvector real: la ingesta pasiva corre por el
 * {@link RagMaterialIndexer} de producción (camino fiel, sin sembrar filas a mano) y las consultas
 * se hacen por {@code POST /api/llm/rag/chat}.
 *
 * <p>Cubre CA1 (la consulta cita solo la v2 y no reutiliza caché), CA2 (mismo hash no crea versión
 * nueva), CA3 (no se activa una versión sin chunks o retirada) y CA4 (ninguna consulta concurrente
 * mezcla fragmentos de ambas versiones).
 */
class RagShadowIndexingFlowIT extends AbstractIntegrationIT {
  private static final String CONTENT_ID = "cnt-1";
  private static final String QUESTION = "¿Cómo se balancea un árbol AVL al insertar un nodo?";
  private static final String V1_TEXT =
      QUESTION
          + " Guía de la versión uno del apunte, con el detalle suficiente para superar el umbral"
          + " de calidad de la ingesta y generar al menos un fragmento indexable.";
  private static final String V2_TEXT =
      QUESTION
          + " Guía de la versión dos, reescrita y ampliada, con el detalle suficiente para superar"
          + " el umbral de calidad de la ingesta y generar al menos un fragmento indexable.";

  @Autowired RagDocumentRepository documents;
  @Autowired RagVersionActivationService activation;
  @Autowired RagQueryGuardrail guardrail;
  @Autowired RagMaterialIndexer indexer;
  @Autowired RagIngestionJobRepository jobQueue;
  @Autowired VectorStorePort vectorStore;
  @Autowired EmbeddingInvocationService embeddings;

  private final UUID cohort = UUID.randomUUID();
  private final UUID learner = UUID.randomUUID();
  private final List<UUID> createdDocuments = new ArrayList<>();

  /** La base es compartida entre ITs: fija la política de laboratorio (minScore=-1, minChunks=1)
   * para que el chat tenga respaldo con los embeddings simulados. */
  @BeforeEach
  void useLabSupportPolicy() {
    ownCourse(cohort);
    jdbc.update(
        "update llm.rag_support_settings set min_score = -1, top_k = 8, min_chunks = 1,"
            + " exclude_suspect_chunks = false, updated_by_user_id = null where organization_id = 'a0000000-0000-4000-8000-000000000001'");
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.rag_ingestion_jobs where course_cohort_id = ?", cohort);
    createdDocuments.forEach(id -> jdbc.update("delete from llm.rag_documents where id = ?", id));
    createdDocuments.clear();
    jdbc.update(
        "update llm.rag_support_settings set min_score = -1, top_k = 8, min_chunks = 1,"
            + " exclude_suspect_chunks = false, updated_by_user_id = null where organization_id = 'a0000000-0000-4000-8000-000000000001'");
  }

  // ------------------------------------------------------------------ CA1 + CA2

  @Test
  void activationSwitchesTheCitedVersionAndDropsTheStaleCache() throws Exception {
    RagDocument v1 = ingestVersion(1, V1_TEXT);
    RagDocument v2 = ingestVersion(2, V2_TEXT);

    // Ingesta pasiva (Tarea #4605): la v2 espera inactiva, la v1 sigue vigente.
    assertThat(v1.active()).isTrue();
    assertThat(v2.active()).isFalse();

    // 1ª consulta: responde y se cachea.
    JsonNode first = chat(QUESTION, v1.id(), v2.id());
    assertThat(first.path("estado").asText()).isEqualTo("OK");
    assertThat(first.path("cached").asBoolean()).isFalse();
    assertThat(first.path("fuentes")).isNotEmpty();
    // 2ª consulta idéntica: hit de caché.
    assertThat(chat(QUESTION, v1.id(), v2.id()).path("cached").asBoolean()).isTrue();

    // Activación atómica de la v2.
    assertThat(activate(v2.id()).getResponse().getStatus()).isEqualTo(200);
    assertThat(documents.findById(v1.id()).orElseThrow().active()).isFalse();
    assertThat(documents.findById(v2.id()).orElseThrow().active()).isTrue();

    // CA1: la caché previa de la cohorte (clave fuentes=v1) quedó purgada.
    assertThat(guardrail.getCachedResponse(cohort + "|" + v1.id(), QUESTION)).isEmpty();

    // CA1: la consulta posterior no es cache hit y cita únicamente la v2.
    JsonNode after = chat(QUESTION, v1.id(), v2.id());
    assertThat(after.path("cached").asBoolean()).isFalse();
    assertThat(after.path("estado").asText()).isEqualTo("OK");
    assertThat(after.path("fuentes")).isNotEmpty();
    after
        .path("fuentes")
        .forEach(citation -> assertThat(citation.path("document_id").asText()).isEqualTo(v2.id().toString()));

    // CA2: reingestar el mismo contenido no crea una versión nueva ni duplica registros.
    RagDocument again = ingestVersion(3, V2_TEXT);
    assertThat(again.id()).isEqualTo(v2.id());
    assertThat(documentCount()).isEqualTo(2);
  }

  // ------------------------------------------------------------------ CA2 (medible)

  /**
   * Criterio medible del versionado sin duplicados: el mismo archivo dos veces indexa una sola
   * versión (aunque se reingeste con una versión mayor), y un archivo modificado crea una versión
   * nueva e independiente sin tocar la vigente.
   */
  @Test
  void identicalMaterialDoesNotDuplicateButAModifiedOneCreatesAnIndependentVersion() {
    RagDocument v1 = ingestVersion(1, V1_TEXT);
    assertThat(documentCount()).isEqualTo(1);

    // Mismo contenido, incluso declarando una versión posterior: no crea una segunda versión.
    RagDocument repeated = ingestVersion(2, V1_TEXT);
    assertThat(repeated.id()).isEqualTo(v1.id());
    assertThat(documentCount()).isEqualTo(1);

    // Contenido distinto (hash nuevo): versión nueva aislada, la vigente no se altera.
    RagDocument modified = ingestVersion(3, V2_TEXT);
    assertThat(modified.id()).isNotEqualTo(v1.id());
    assertThat(modified.active()).isFalse();
    assertThat(documents.findById(v1.id()).orElseThrow().active()).isTrue();
    assertThat(documentCount()).isEqualTo(2);
  }

  // ------------------------------------------------------------------ CA3 (negativos)

  @Test
  void aVersionWithoutChunksOrRetiredCannotBeActivated() throws Exception {
    // Sin chunks: la v1 nunca se indexó.
    RagDocument empty = material("cnt-empty", 0, false);
    documents.saveMaterial(empty, source("cnt-empty", 1), "hash-empty");
    createdDocuments.add(empty.id());
    var emptyResponse = activate(empty.id());
    assertThat(emptyResponse.getResponse().getStatus()).isEqualTo(409);
    assertThat(emptyResponse.getResponse().getContentAsString())
        .contains("document_cannot_be_activated");

    // Retirada: aunque tenga chunks, no puede reactivarse.
    RagDocument retired = material("cnt-retired", 3, false);
    documents.saveMaterial(retired, source("cnt-retired", 1), "hash-retired");
    createdDocuments.add(retired.id());
    documents.retire(retired.id());
    assertThat(activate(retired.id()).getResponse().getStatus()).isEqualTo(409);
  }

  // ------------------------------------------------------------------ CA4 (concurrencia)

  @Test
  void concurrentQueriesNeverMixFragmentsOfBothVersions() throws Exception {
    RagDocument v1 = ingestVersion(1, V1_TEXT);
    RagDocument v2 = ingestVersion(2, V2_TEXT);
    float[] queryVector = embeddings.embed(QUESTION, Duration.ofSeconds(8)).vector();

    int iterations = 300;
    AtomicReference<String> mixed = new AtomicReference<>();
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<?> reader =
          pool.submit(
              () -> {
                await(start);
                for (int i = 0; i < iterations && mixed.get() == null; i++) {
                  List<DocumentChunk> chunks =
                      vectorStore.searchTopK(cohort, List.of(v1.id(), v2.id()), queryVector, 8);
                  Set<UUID> distinct =
                      chunks.stream().map(DocumentChunk::documentId).collect(Collectors.toSet());
                  if (distinct.size() > 1) {
                    mixed.set(distinct.toString());
                  }
                }
              });
      Future<?> switcher =
          pool.submit(
              () -> {
                await(start);
                activation.activate(v2.id(), cohort);
              });
      start.countDown();
      reader.get(30, TimeUnit.SECONDS);
      switcher.get(30, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }

    assertThat(mixed.get())
        .as("ninguna consulta concurrente ve fragmentos de ambas versiones a la vez")
        .isNull();
    assertThat(documents.findById(v1.id()).orElseThrow().active()).isFalse();
    assertThat(documents.findById(v2.id()).orElseThrow().active()).isTrue();
  }

  @Test
  void garbageCollectionPurgesChunksOlderThanNMinusOne() {
    RagDocument v1 = ingestVersion(1, V1_TEXT);
    activation.activate(v1.id(), cohort);

    RagDocument v2 = ingestVersion(2, V2_TEXT);
    activation.activate(v2.id(), cohort);

    RagDocument v3 = ingestVersion(3, V1_TEXT + " versión tres con modificaciones para nuevo hash.");
    activation.activate(v3.id(), cohort);

    Integer v1Chunks = jdbc.queryForObject(
        "select count(*) from llm.rag_chunks where document_id = ?", Integer.class, v1.id());
    Integer v2Chunks = jdbc.queryForObject(
        "select count(*) from llm.rag_chunks where document_id = ?", Integer.class, v2.id());
    Integer v3Chunks = jdbc.queryForObject(
        "select count(*) from llm.rag_chunks where document_id = ?", Integer.class, v3.id());

    assertThat(v1Chunks).as("los fragmentos de v1 (<= N-2) deben purgarse por política GC N-1").isZero();
    assertThat(documents.findById(v1.id()).orElseThrow().chunkCount()).isZero();
    String hash = jdbc.queryForObject(
        "select content_hash from llm.rag_documents where id = ?", String.class, v1.id());
    assertThat(documents.findNotRetiredByCourseAndHash(cohort, hash)).isEmpty();
    assertThat(v2Chunks).as("los fragmentos de v2 (N-1) deben conservarse").isGreaterThan(0);
    assertThat(v3Chunks).as("los fragmentos de v3 (activa) deben existir").isGreaterThan(0);
  }

  @Test
  void garbageCollectionPreservesChunksWithAnActiveMaterialLink() {
    RagDocument v1 = ingestVersion(1, V1_TEXT);
    activation.activate(v1.id(), cohort);
    RagDocument v2 = ingestVersion(2, V2_TEXT);
    activation.activate(v2.id(), cohort);
    documents.linkMaterial(cohort, "other-material", v1.id(), true);

    RagDocument v3 = ingestVersion(3, V1_TEXT + " modified version three");
    activation.activate(v3.id(), cohort);

    Integer chunks = jdbc.queryForObject(
        "select count(*) from llm.rag_chunks where document_id = ?", Integer.class, v1.id());
    assertThat(chunks).isGreaterThan(0);
    assertThat(documents.findById(v1.id()).orElseThrow().chunkCount()).isGreaterThan(0);
  }

  @Test
  void shadowIndexingPreservesActiveVersionOnFailure() {
    RagDocument v1 = ingestVersion(1, V1_TEXT);
    activation.activate(v1.id(), cohort);
    assertThat(documents.findById(v1.id()).orElseThrow().active()).isTrue();

    // Ingesta de v2 falla (por ejemplo lista de páginas vacía)
    RagIngestionJob job = jobQueue.enqueue(cohort, source(CONTENT_ID, 2)).orElseThrow();
    jdbc.update("update llm.rag_ingestion_jobs set state = 'RUNNING' where id = ?", job.id());

    assertThatThrownBy(() -> indexer.ingestText(jobQueue.findById(job.id()).orElseThrow(), List.of()))
        .isInstanceOf(Exception.class);

    // La versión activa v1 sigue activa e intacta (zero-downtime)
    assertThat(documents.findById(v1.id()).orElseThrow().active()).isTrue();
  }

  // ------------------------------------------------------------------ Apoyo

  /** Ingesta real (camino fiel): encola, marca RUNNING y ejecuta el indexador de producción. */
  private RagDocument ingestVersion(int version, String pageText) {
    RagIngestionJob job = jobQueue.enqueue(cohort, source(CONTENT_ID, version)).orElseThrow();
    jdbc.update("update llm.rag_ingestion_jobs set state = 'RUNNING' where id = ?", job.id());
    RagDocument document = indexer.ingestText(jobQueue.findById(job.id()).orElseThrow(),
            List.of(new ExtractedPage(1, pageText)))
        .document();
    if (!createdDocuments.contains(document.id())) {
      createdDocuments.add(document.id());
    }
    return document;
  }

  private RagDocument material(String contentId, int chunkCount, boolean active) {
    return new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), cohort, OffsetDateTime.now()),
        new RagDocument.Metadata(contentId + ".pdf", 100, 1, chunkCount, "preview"),
        new RagDocument.Lifecycle(active));
  }

  private RagIngestionJob.Source source(String contentId, int version) {
    return new RagIngestionJob.Source(contentId, SourceType.LINK, "https://x", null, version, null);
  }

  private org.springframework.test.web.servlet.MvcResult activate(UUID documentId) throws Exception {
    return mvc.perform(
            TutorRagIT.cohortTeacher(
                TutorRagIT.practice(
                    post("/api/llm/rag/documents/" + documentId + "/activate")),
                cohort))
        .andReturn();
  }

  private JsonNode chat(String pregunta, UUID... documentIds) throws Exception {
    String ids =
        java.util.Arrays.stream(documentIds)
            .map(id -> "\"" + id + "\"")
            .collect(Collectors.joining(","));
    String payload =
        "{\"course_cohort_id\":\""
            + cohort
            + "\",\"learner_id\":\""
            + learner
            + "\",\"document_ids\":["
            + ids
            + "],\"pregunta\":\""
            + pregunta
            + "\"}";
    return body(
        mvc.perform(
                TutorRagIT.cohortTeacher(
                        TutorRagIT.practiceAs(UUID.randomUUID(), post("/api/llm/rag/chat")), cohort)
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .content(payload))
            .andExpect(status().isOk()));
  }

  private int documentCount() {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from llm.rag_documents where course_cohort_id = ? and content_id = ?",
            Integer.class,
            cohort,
            CONTENT_ID);
    return count == null ? 0 : count;
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await();
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
    }
  }
}
