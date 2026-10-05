package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorStoreAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaRegistry;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * #6686 con Postgres real: dos pedidos simultáneos con el mismo message_id se serializan con el
 * advisory lock y el segundo repite el resultado guardado en llm.agent_mentions, sin volver a
 * consultar el RAG, descontar cuota ni invocar el modelo.
 */
@DisplayName("#6686 — Idempotencia de menciones por message_id (advisory lock real)")
class AgentMentionIdempotencyIT extends AbstractIntegrationIT {

  private static final String TEXT = "Una pila es una estructura LIFO de datos.";

  @MockitoBean ModelInvocationService models;
  @MockitoSpyBean TutorRagContextPort ragContext;
  @Autowired RagDocumentRepository documents;
  @Autowired PgVectorStoreAdapter vectorStore;
  @Autowired EmbeddingInvocationService embeddings;
  @Autowired QuotaRegistry quotas;

  @AfterEach
  void resetMocks() {
    reset(models, ragContext);
  }

  private void indexMaterial(UUID cohort) {
    UUID documentId = UUID.randomUUID();
    documents.save(
        new RagDocument(
            new RagDocument.Identity(documentId, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("apunte-pilas.pdf", 100, 1, 1, "preview"),
            new RagDocument.Lifecycle(true)),
        "pdf".getBytes(StandardCharsets.UTF_8));
    vectorStore.indexChunks(
        documentId,
        List.of(DocumentChunk.nuevo(cohort, documentId, "apunte-pilas.pdf", 1, 0, TEXT)),
        List.of(embeddings.embed(TEXT, Duration.ofSeconds(5))));
  }

  private int waitingAdvisoryLocks() {
    return jdbc.queryForObject(
        "select count(*) from pg_locks where locktype = 'advisory' and not granted", Integer.class);
  }

  private MockHttpServletResponse mention(String messageId, UUID cohort, String student)
      throws Exception {
    return mvc.perform(
            post("/api/llm/v1/agent/mentions")
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", "chat-service")
                .header("X-Service-Scopes", "llm.agent.mention")
                .header("X-Request-Id", "req-" + UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "message_id", messageId,
                            "cohort_id", cohort.toString(),
                            "thread_id", "th-" + messageId,
                            "sender_role", "student",
                            "student_id", student,
                            "text", "@agente ¿qué es una pila?"))))
        .andReturn()
        .getResponse();
  }

  @Test
  @DisplayName("Dos pedidos simultáneos: un solo RAG, una cuota y un modelo; la misma respuesta")
  void twoConcurrentRequestsWithTheSameMessageIdConsumeOnce() throws Exception {
    UUID cohort = UUID.randomUUID();
    indexMaterial(cohort);
    String messageId = "msg-idem-" + UUID.randomUUID();
    String student = "al-idem-" + UUID.randomUUID();
    int quotaBefore = quotas.getRemaining(QuotaRegistry.FUNCTION_AGENT, student);
    // El modelo del primer pedido no responde hasta ver al segundo esperando el advisory lock.
    AtomicBoolean secondWaitedForTheLock = new AtomicBoolean();
    when(models.invoke(eq(ModelFunction.TUTOR), anyString(), anyString(), any()))
        .thenAnswer(
            invocation -> {
              long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
              while (waitingAdvisoryLocks() == 0 && System.nanoTime() < deadline) {
                Thread.sleep(20);
              }
              secondWaitedForTheLock.set(waitingAdvisoryLocks() > 0);
              return new ModelInvocationResult("Una pila es LIFO.", "fake", "fake-tutor");
            });

    ExecutorService pool = Executors.newFixedThreadPool(2);
    MockHttpServletResponse first;
    MockHttpServletResponse second;
    try {
      Future<MockHttpServletResponse> a = pool.submit(() -> mention(messageId, cohort, student));
      Future<MockHttpServletResponse> b = pool.submit(() -> mention(messageId, cohort, student));
      first = a.get(30, TimeUnit.SECONDS);
      second = b.get(30, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }

    assertThat(secondWaitedForTheLock).as("el segundo pedido esperó el advisory lock").isTrue();
    assertThat(first.getStatus()).isEqualTo(200);
    assertThat(second.getStatus()).isEqualTo(200);
    assertThat(json.readTree(second.getContentAsString()))
        .isEqualTo(json.readTree(first.getContentAsString()));
    assertThat(json.readTree(first.getContentAsString()).path("status").asText()).isEqualTo("OK");
    verify(ragContext, times(1)).contextFor(eq(cohort), anyString());
    verify(models, times(1)).invoke(eq(ModelFunction.TUTOR), anyString(), anyString(), any());
    assertThat(quotaBefore - quotas.getRemaining(QuotaRegistry.FUNCTION_AGENT, student))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.agent_mentions where message_id = ?",
                Integer.class,
                messageId))
        .isEqualTo(1);
    assertThat(waitingAdvisoryLocks()).isZero();
  }

  @Test
  @DisplayName("Un reintento posterior de una respuesta repite texto y citas desde la tabla")
  void aLaterRetryReplaysTheStoredAnswer() throws Exception {
    UUID cohort = UUID.randomUUID();
    indexMaterial(cohort);
    String messageId = "msg-retry-" + UUID.randomUUID();
    when(models.invoke(eq(ModelFunction.TUTOR), anyString(), anyString(), any()))
        .thenReturn(new ModelInvocationResult("Una pila es LIFO.", "fake", "fake-tutor"));

    var first = json.readTree(mention(messageId, cohort, "al-r1").getContentAsString());
    var retry = json.readTree(mention(messageId, cohort, "al-r2").getContentAsString());

    assertThat(retry).isEqualTo(first);
    assertThat(retry.path("citations")).isNotEmpty();
    verify(models, times(1)).invoke(eq(ModelFunction.TUTOR), anyString(), anyString(), any());
  }
}
