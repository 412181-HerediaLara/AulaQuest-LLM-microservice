package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorStoreAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaRegistry;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * #6686 con Postgres real (V65 + V68): la mención reserva su message_id en llm.agent_mentions, sin
 * retener conexiones; un pedido simultáneo espera el resultado guardado y lo repite sin volver a
 * consultar el RAG, descontar cuota ni invocar el modelo.
 */
@DisplayName("#6686 — Idempotencia de menciones por message_id (reserva en tabla)")
class AgentMentionIdempotencyIT extends AbstractIntegrationIT {

  private static final String TEXT = "Una pila es una estructura LIFO de datos.";

  @MockitoBean ModelInvocationService models;
  @MockitoSpyBean TutorRagContextPort ragContext;
  @MockitoSpyBean AgentMentionLogPort mentionLog;
  @Autowired RagDocumentRepository documents;
  @Autowired PgVectorStoreAdapter vectorStore;
  @Autowired EmbeddingInvocationService embeddings;
  @Autowired QuotaRegistry quotas;
  @Autowired DataSource dataSource;

  @AfterEach
  void resetMocks() {
    reset(models, ragContext, mentionLog);
  }

  private UUID cohortWithMaterial() {
    UUID cohort = UUID.randomUUID();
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
    return cohort;
  }

  private void modelAnswers() {
    when(models.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult("Una pila es LIFO.", "fake", "fake-tutor"));
  }

  private long claimCalls() {
    return mockingDetails(mentionLog).getInvocations().stream()
        .filter(invocation -> "claim".equals(invocation.getMethod().getName()))
        .count();
  }

  private MockHttpServletResponse mention(
      String messageId, UUID cohort, String thread, String student) throws Exception {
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
                            "thread_id", thread,
                            "sender_role", "student",
                            "student_id", student,
                            "text", "@agente ¿qué es una pila?"))))
        .andReturn()
        .getResponse();
  }

  private Map<String, Object> row(String messageId) {
    return jdbc.queryForMap(
        "select outcome, reply_text from llm.agent_mentions where message_id = ?", messageId);
  }

  @Test
  @DisplayName("V68/V166 conservan un CHECK de outcome y agregan las guardas económicas")
  void v68ReplacedTheOutcomeCheckOfV65() {
    // Si el CHECK en línea de V65 tuviera otro nombre, el DROP IF EXISTS no haría nada y
    // quedarían dos CHECK sobre outcome: el viejo seguiría rechazando 'processing'.
    List<Map<String, Object>> checks =
        jdbc.queryForList(
            "select conname, pg_get_constraintdef(oid) as def from pg_constraint"
                + " where conrelid = 'llm.agent_mentions'::regclass and contype = 'c'"
                + " order by conname");

    assertThat(checks)
        .extracting(check -> check.get("conname"))
        .containsExactly(
            "agent_mentions_context_type_check", "agent_mentions_economic_error_check",
            "agent_mentions_fingerprint_format", "agent_mentions_organization_required",
            "agent_mentions_outcome_check",
            "agent_mentions_reply_only_when_answered", "agent_mentions_source_check");
    assertThat(checks.stream().filter(check -> "agent_mentions_outcome_check".equals(check.get("conname"))))
        .singleElement().satisfies(check -> assertThat((String) check.get("def"))
            .contains("'processing'", "'loop_suspected'", "'economic_rejected'", "'failed'"));
    String messageId = "msg-v68-" + UUID.randomUUID();
    jdbc.update(
        "insert into llm.agent_mentions (message_id, course_cohort_id, thread_id, outcome,"
            + " mention_text) values (?, ?, 'th', 'processing', 'x')",
        messageId,
        UUID.randomUUID());
    assertThat(row(messageId).get("outcome")).isEqualTo("processing");
    assertThatThrownBy(() -> jdbc.update("update llm.agent_mentions set request_fingerprint = 'invalid' where message_id = ?", messageId))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> jdbc.update("update llm.agent_mentions set outcome = 'economic_rejected',"
        + " economic_error_code = 'UNTRUSTED' where message_id = ?", messageId))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThat(row(messageId).get("outcome")).isEqualTo("processing");
    jdbc.update("update llm.agent_mentions set outcome = 'economic_rejected', request_fingerprint = ?,"
        + " economic_error_code = 'AI_BALANCE_EXHAUSTED' where message_id = ?", "a".repeat(64), messageId);
    assertThat(row(messageId).get("outcome")).isEqualTo("economic_rejected");
  }

  @Test
  @DisplayName("Dos pedidos simultáneos: un solo RAG, una cuota y un modelo; la misma respuesta")
  void twoConcurrentRequestsWithTheSameMessageIdConsumeOnce() throws Exception {
    UUID cohort = cohortWithMaterial();
    String messageId = "msg-idem-" + UUID.randomUUID();
    String student = "al-idem-" + UUID.randomUUID();
    int quotaBefore = quotas.getRemaining(QuotaRegistry.FUNCTION_AGENT, student);
    // El modelo del primer pedido no responde hasta que el segundo choca con la reserva.
    AtomicBoolean secondHitTheClaim = new AtomicBoolean();
    when(models.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any()))
        .thenAnswer(
            invocation -> {
              long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
              while (claimCalls() < 2 && System.nanoTime() < deadline) {
                Thread.sleep(10);
              }
              secondHitTheClaim.set(claimCalls() >= 2);
              return new ModelInvocationResult("Una pila es LIFO.", "fake", "fake-tutor");
            });

    ExecutorService pool = Executors.newFixedThreadPool(2);
    MockHttpServletResponse first;
    MockHttpServletResponse second;
    try {
      Future<MockHttpServletResponse> a =
          pool.submit(() -> mention(messageId, cohort, "th-" + messageId, student));
      Future<MockHttpServletResponse> b =
          pool.submit(() -> mention(messageId, cohort, "th-" + messageId, student));
      first = a.get(30, TimeUnit.SECONDS);
      second = b.get(30, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }

    assertThat(secondHitTheClaim).as("el segundo pedido chocó con la reserva").isTrue();
    assertThat(first.getStatus()).isEqualTo(200);
    assertThat(second.getStatus()).isEqualTo(200);
    assertThat(json.readTree(second.getContentAsString()))
        .isEqualTo(json.readTree(first.getContentAsString()));
    assertThat(json.readTree(first.getContentAsString()).path("status").asText()).isEqualTo("OK");
    verify(ragContext, times(1)).contextFor(eq(cohort), anyString(), any());
    verify(models, times(1)).invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any());
    assertThat(quotaBefore - quotas.getRemaining(QuotaRegistry.FUNCTION_AGENT, student))
        .isEqualTo(1);
    assertThat(row(messageId).get("outcome")).isEqualTo("answered");
  }

  @Test
  @DisplayName("Más menciones simultáneas que conexiones del pool: todas responden 200")
  void moreConcurrentMentionsThanPoolConnectionsNeverExhaustThePool() throws Exception {
    int poolSize = ((HikariDataSource) dataSource).getMaximumPoolSize();
    int mentions = poolSize + 5;
    UUID cohort = cohortWithMaterial();
    when(models.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any()))
        .thenAnswer(
            invocation -> {
              Thread.sleep(300);
              return new ModelInvocationResult("Una pila es LIFO.", "fake", "fake-tutor");
            });

    ExecutorService pool = Executors.newFixedThreadPool(mentions);
    List<Future<MockHttpServletResponse>> responses = new ArrayList<>();
    try {
      for (int i = 0; i < mentions; i++) {
        String id = "msg-pool-" + i + "-" + UUID.randomUUID();
        responses.add(pool.submit(() -> mention(id, cohort, "th-" + id, "al-" + id)));
      }
      for (Future<MockHttpServletResponse> response : responses) {
        assertThat(response.get(20, TimeUnit.SECONDS).getStatus()).isEqualTo(200);
      }
    } finally {
      pool.shutdownNow();
    }
    verify(models, times(mentions)).invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any());
  }

  @Test
  @DisplayName("Reintentar el mismo mensaje en el mismo hilo no dispara el anti-bucle")
  void retriesOfTheSameMessageDoNotTripTheLoopBreaker() throws Exception {
    UUID cohort = cohortWithMaterial();
    modelAnswers();
    String messageId = "msg-loop-" + UUID.randomUUID();
    String thread = "th-loop-" + messageId;

    String first = mention(messageId, cohort, thread, "al-loop").getContentAsString();
    for (int i = 0; i < 6; i++) {
      MockHttpServletResponse retry = mention(messageId, cohort, thread, "al-loop");
      assertThat(retry.getStatus()).isEqualTo(200);
      assertThat(json.readTree(retry.getContentAsString())).isEqualTo(json.readTree(first));
    }
    verify(models, times(1)).invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any());
  }

  @Test
  @DisplayName("Una reserva vencida (instancia caída) se retoma y se completa")
  void aStaleClaimIsTakenOver() throws Exception {
    UUID cohort = cohortWithMaterial();
    modelAnswers();
    String messageId = "msg-stale-" + UUID.randomUUID();
    jdbc.update(
        "insert into llm.agent_mentions (message_id, course_cohort_id, thread_id, outcome,"
            + " mention_text, created_at) values (?, ?, 'th', 'processing', 'x',"
            + " now() - interval '10 minutes')",
        messageId,
        cohort);

    MockHttpServletResponse response = mention(messageId, cohort, "th-" + messageId, "al-stale");

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(row(messageId).get("outcome")).isEqualTo("answered");
  }

  @Test
  @DisplayName("Un 429 de cuota de un día UTC anterior se procesa de nuevo y la fila se actualiza")
  void aQuotaCutFromAPreviousDayIsProcessedAgain() throws Exception {
    UUID cohort = cohortWithMaterial();
    modelAnswers();
    String messageId = "msg-quota-" + UUID.randomUUID();
    jdbc.update(
        "insert into llm.agent_mentions (message_id, course_cohort_id, thread_id, outcome,"
            + " mention_text, created_at) values (?, ?, 'th', 'quota_exceeded', 'x',"
            + " now() - interval '2 days')",
        messageId,
        cohort);

    MockHttpServletResponse response = mention(messageId, cohort, "th-" + messageId, "al-quota");

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(row(messageId).get("outcome")).isEqualTo("answered");
    assertThat((String) row(messageId).get("reply_text")).isNotBlank();
  }

  @Test
  @DisplayName("Un 429 de cuota de hoy se repite sin procesar")
  void aQuotaCutFromTodayIsReplayed() throws Exception {
    UUID cohort = cohortWithMaterial();
    String messageId = "msg-quota-hoy-" + UUID.randomUUID();
    jdbc.update(
        "insert into llm.agent_mentions (message_id, course_cohort_id, thread_id, outcome,"
            + " mention_text) values (?, ?, 'th', 'quota_exceeded', 'x')",
        messageId,
        cohort);

    MockHttpServletResponse response = mention(messageId, cohort, "th-" + messageId, "al-hoy");

    assertThat(response.getStatus()).isEqualTo(429);
    assertThat(response.getHeader("Retry-After")).isNotBlank();
    assertThat(row(messageId).get("outcome")).isEqualTo("quota_exceeded");
    verify(models, times(0)).invokeWithActor(any(), anyString(), anyString(), any(), any());
  }
}
