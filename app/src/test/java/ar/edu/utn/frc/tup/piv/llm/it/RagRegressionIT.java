package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorStoreAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaRegistry;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * LLM-EP09-H08 #4004 — Suite de regresión del RAG con fixtures fijos y pgvector real. Falla si se
 * rompe el filtro obligatorio por cohorte y material, la abstención sin respaldo (0 tokens, sin
 * modelo) o la exclusión de documentos retirados.
 *
 * <p>Esta clase cubre solo los huecos de punta a punta (endpoint → contexto del modelo → citas). Los
 * casos que ya existían no se duplican: llevan el mismo tag {@value #TAG} y la suite completa corre
 * con {@code ./mvnw verify -Dgroups=rag-regression}. Ver {@code PgVectorStoreAdapterIT},
 * {@code RagDocumentRepositoryIT}, {@code AgentCohortIsolationIT}, {@code RagAbstentionH04BddIT} y
 * {@code TutorRagIT}.
 */
@Tag(RagRegressionIT.TAG)
@DisplayName("RAG-REGRESIÓN · #4004 — cohorte, abstención y documentos retirados de punta a punta")
class RagRegressionIT extends AbstractIntegrationIT {

  /** Tag común de la suite de regresión del RAG. */
  static final String TAG = "rag-regression";

  // ------------------------------------------------------------------ Fixtures fijos

  private static final UUID COHORT = UUID.fromString("40040000-0000-4000-8000-00000000000a");
  private static final UUID OTHER_COHORT = UUID.fromString("40040000-0000-4000-8000-00000000000b");
  private static final UUID OWN_DOC = UUID.fromString("40040000-0000-4000-8000-0000000000a1");
  private static final UUID RETIRED_DOC = UUID.fromString("40040000-0000-4000-8000-0000000000a2");
  private static final UUID FOREIGN_DOC = UUID.fromString("40040000-0000-4000-8000-0000000000b1");

  private static final String OWN_NAME = "regresion-propio.pdf";
  private static final String OWN_TEXT =
      "REG-PROPIO: una pila es una estructura LIFO donde el último en entrar es el primero en salir.";
  private static final String RETIRED_TEXT =
      "REG-RETIRADO: versión vieja del apunte de pilas que ya no debe usarse en ninguna respuesta.";
  private static final String FOREIGN_TEXT =
      "REG-AJENO: material de otra cohorte sobre pilas que nunca debe verse desde esta cohorte.";

  private static final String CITING_ANSWER =
      "Según [Fuente: \"" + OWN_NAME + "\" | Página 1], una pila es LIFO.";

  @MockitoBean ModelInvocationService models;
  @Autowired RagDocumentRepository documents;
  @Autowired PgVectorStoreAdapter vectorStore;
  @Autowired EmbeddingInvocationService embeddings;
  @Autowired QuotaRegistry quotas;
  @Autowired AgentMentionService agent;

  @BeforeEach
  void seedFixtures() {
    ownCourse(COHORT);
    // Misma organización: el otro curso es ajeno por cohorte, no por organización.
    ownCourse(OTHER_COHORT);
    index(OWN_DOC, COHORT, OWN_NAME, OWN_TEXT, true);
    index(RETIRED_DOC, COHORT, "regresion-retirado.pdf", RETIRED_TEXT, false);
    index(FOREIGN_DOC, OTHER_COHORT, "regresion-ajeno.pdf", FOREIGN_TEXT, true);
    quotas.resetAll();
    supportPolicy(-1);
  }

  @AfterEach
  void restoreLabPolicy() {
    // Mismos valores que deja RagSupportLabDefaultsSeed y restauran los demás ITs del RAG.
    jdbc.update(
        "update llm.rag_support_settings set min_score = -1, top_k = 8, min_chunks = 1,"
            + " exclude_suspect_chunks = false, updated_by_user_id = null where organization_id = 'a0000000-0000-4000-8000-000000000001'");
    reset(models);
    // El contexto se comparte entre ITs: el modo conversacional vuelve a su valor por defecto.
    agent.setConversational(true);
  }

  /** Idempotente: los fixtures tienen ids fijos y el contenedor se comparte entre métodos. */
  private void index(UUID id, UUID cohort, String name, String text, boolean active) {
    if (documents.findById(id).isPresent()) {
      return;
    }
    documents.save(
        new RagDocument(
            new RagDocument.Identity(id, cohort, OffsetDateTime.parse("2026-01-01T00:00:00Z")),
            new RagDocument.Metadata(name, 100, 1, 1, "preview"),
            new RagDocument.Lifecycle(active)),
        "pdf".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    vectorStore.indexChunks(
        id,
        List.of(DocumentChunk.nuevo(cohort, id, name, 1, 0, text)),
        List.of(embeddings.embed(text, Duration.ofSeconds(5))));
  }

  private void supportPolicy(double minScore) {
    jdbc.update(
        "update llm.rag_support_settings set min_score = ?, top_k = 8, min_chunks = 1,"
            + " exclude_suspect_chunks = false where organization_id = 'a0000000-0000-4000-8000-000000000001'",
        minScore);
  }

  private void modelAnswers(String text) {
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), any()))
        .thenReturn(new ModelInvocationResult(text, "fake", "fake-tutor"));
  }

  /** Prompt de sistema + usuario efectivamente enviados al modelo. */
  private String promptSentToTheModel() {
    ArgumentCaptor<String> system = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
    verify(models).invokeTutorWithActor(system.capture(), user.capture(), any(), any(), any());
    return system.getValue() + "\n" + user.getValue();
  }

  private JsonNode chat(String pregunta, UUID... documentIds) throws Exception {
    String ids =
        String.join(
            ",", java.util.Arrays.stream(documentIds).map(id -> "\"" + id + "\"").toList());
    return body(
        mvc.perform(
                TutorRagIT.cohortTeacher(
                        TutorRagIT.practiceAs(UUID.randomUUID(), post("/api/llm/rag/chat")), COHORT)
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .content(
                        "{\"course_cohort_id\":\"" + COHORT + "\",\"learner_id\":\""
                            + UUID.randomUUID() + "\",\"document_ids\":[" + ids
                            + "],\"pregunta\":\"" + pregunta + "\"}"))
            .andExpect(status().isOk()));
  }

  private static List<String> citedDocuments(JsonNode answer) {
    return answer.path("fuentes").findValuesAsText("document_id");
  }

  // ------------------------------------------------------------------ 1. Cohorte y material

  @Test
  @DisplayName("RAG-REGRESIÓN · 1a. Pedir solo un documento de otra cohorte se abstiene sin modelo")
  void aForeignDocumentAloneIsNeverRetrievedNorCited() throws Exception {
    JsonNode answer = chat("¿Qué dice el material ajeno sobre pilas? (1a)", FOREIGN_DOC);

    assertThat(answer.path("estado").asText()).isEqualTo("BLOCKED_NO_SOURCE");
    assertThat(answer.path("fuentes")).isEmpty();
    assertThat(answer.path("tokens_gastados").asInt()).isZero();
    verifyNoInteractions(models);
  }

  @Test
  @DisplayName("RAG-REGRESIÓN · 1b. Mezclado con uno propio, el ajeno no entra al contexto ni se cita")
  void aForeignDocumentMixedWithAnOwnOneNeverReachesTheModel() throws Exception {
    modelAnswers(CITING_ANSWER);

    JsonNode answer = chat("¿Qué es una pila? (1b)", OWN_DOC, FOREIGN_DOC);

    assertThat(answer.path("estado").asText()).isEqualTo("OK");
    assertThat(citedDocuments(answer)).containsOnly(OWN_DOC.toString());
    assertThat(promptSentToTheModel()).contains("REG-PROPIO").doesNotContain("REG-AJENO");
  }

  // ------------------------------------------------------------------ 2. Abstención

  @Test
  @DisplayName("RAG-REGRESIÓN · 2. Una mención al agente sin respaldo se abstiene sin modelo ni cuota")
  void anAgentMentionWithoutSupportAbstainsWithZeroTokens() throws Exception {
    // La abstención sin modelo es el comportamiento con el modo conversacional apagado.
    agent.setConversational(false);
    supportPolicy(0.99);
    String student = "reg-alumno-abstencion";
    int quotaBefore = quotas.getRemaining(QuotaRegistry.FUNCTION_AGENT, student);

    JsonNode answer =
        body(
            mvc.perform(
                    post("/api/llm/v1/agent/mentions")
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "chat-service")
                        .header("X-Service-Scopes", "llm.agent.mention")
                        .header("X-Request-Id", "req-reg-abstencion")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            json.writeValueAsString(
                                Map.of(
                                    "message_id", "reg-abstencion-" + UUID.randomUUID(),
                                    "cohort_id", COHORT.toString(),
                                    "thread_id", "reg-hilo-" + UUID.randomUUID(),
                                    "sender_role", "student",
                                    "student_id", student,
                                    "text", "@agente ¿Cuál es la capital de Mongolia?"))))
                .andExpect(status().isOk()));

    assertThat(answer.path("status").asText()).isEqualTo("BLOCKED_NO_SOURCE");
    assertThat(answer.path("citations")).isEmpty();
    assertThat(quotas.getRemaining(QuotaRegistry.FUNCTION_AGENT, student)).isEqualTo(quotaBefore);
    verifyNoInteractions(models);
  }

  @Test
  @DisplayName("Conversacional: lo ajeno al curso se rechaza con amabilidad, sin citas y con cuota")
  void aConversationalAgentDeclinesAnOffTopicMentionKindlyWithoutCitations() throws Exception {
    supportPolicy(0.99);
    String student = "reg-alumno-conversacional";
    int quotaBefore = quotas.getRemaining(QuotaRegistry.FUNCTION_AGENT, student);
    when(models.invokeWithActor(any(ModelFunction.class), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(
            "[FUERA_DEL_CURSO] Con eso no te puedo ayudar, pero si querés vemos algún tema del curso.",
            "tok", "model-v1"));

    JsonNode answer =
        body(
            mvc.perform(
                    post("/api/llm/v1/agent/mentions")
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "chat-service")
                        .header("X-Service-Scopes", "llm.agent.mention")
                        .header("X-Request-Id", "req-reg-conversacional")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            json.writeValueAsString(
                                Map.of(
                                    "message_id", "reg-conversacional-" + UUID.randomUUID(),
                                    "cohort_id", COHORT.toString(),
                                    "thread_id", "reg-hilo-" + UUID.randomUUID(),
                                    "sender_role", "student",
                                    "student_id", student,
                                    "text", "@agente ¿Cuál es la capital de Mongolia?"))))
                .andExpect(status().isOk()));

    assertThat(answer.path("status").asText()).isEqualTo("OK");
    assertThat(answer.path("reply_text").asText())
        .isEqualTo("Con eso no te puedo ayudar, pero si querés vemos algún tema del curso.");
    assertThat(answer.path("citations")).isEmpty();
    assertThat(quotas.getRemaining(QuotaRegistry.FUNCTION_AGENT, student)).isEqualTo(quotaBefore - 1);
    ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
    verify(models).invokeWithActor(any(ModelFunction.class), anyString(), user.capture(), any(), any());
    assertThat(user.getValue()).contains("Estado del material:")
        .doesNotContain("alcanza como fuente para responder").doesNotContain("regresion-ajeno");
  }

  // ------------------------------------------------------------------ 3. Retirados

  @Test
  @DisplayName("RAG-REGRESIÓN · 3a. Pedir solo un documento retirado se abstiene sin modelo")
  void aRetiredDocumentAloneIsNeverUsed() throws Exception {
    JsonNode answer = chat("¿Qué decía el apunte viejo de pilas? (3a)", RETIRED_DOC);

    assertThat(answer.path("estado").asText()).isEqualTo("BLOCKED_NO_SOURCE");
    assertThat(answer.path("fuentes")).isEmpty();
    verifyNoInteractions(models);
  }

  @Test
  @DisplayName("RAG-REGRESIÓN · 3b. Un documento retirado nunca entra al contexto aunque se lo pida")
  void aRetiredDocumentNeverEntersTheContext() throws Exception {
    modelAnswers(CITING_ANSWER);

    JsonNode answer = chat("¿Cómo funciona una pila? (3b)", OWN_DOC, RETIRED_DOC);

    assertThat(answer.path("estado").asText()).isEqualTo("OK");
    assertThat(citedDocuments(answer)).containsOnly(OWN_DOC.toString());
    assertThat(promptSentToTheModel()).contains("REG-PROPIO").doesNotContain("REG-RETIRADO");
  }
}
