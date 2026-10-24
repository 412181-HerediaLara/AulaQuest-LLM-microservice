package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** LLM-EP09-H04 (#3962): abstenciones del chat RAG por motivo en Micrometer, sin la cohorte como
 * etiqueta, y en el log con cohorte, traceparent y X-Request-Id. */
@ExtendWith(OutputCaptureExtension.class)
class RagAbstentionMetricsTest {
  private static final String METRIC = "llm.rag.abstentions";
  private static final String TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private final VectorStorePort vectorStore = mock(VectorStorePort.class);
  private final RagDocumentRepository documents = mock(RagDocumentRepository.class);
  private final IdempotencyRepository idempotency = mock(IdempotencyRepository.class);
  private final ConversationRepository conversations = mock(ConversationRepository.class);
  private final MessageRepository messages = mock(MessageRepository.class);
  private final UUID cohort = UUID.randomUUID();
  private final UUID documentId = UUID.randomUUID();
  private RagChatService service;

  @BeforeEach
  void setUp() {
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    when(conversations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(messages.findByConversationId(any())).thenReturn(List.of());
    when(embeddings.embed(anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[4], "fake", "m"));
    when(documents.findActiveByCourse(cohort))
        .thenReturn(
            List.of(
                new RagDocument(
                    new RagDocument.Identity(documentId, cohort, OffsetDateTime.now()),
                    new RagDocument.Metadata("apunte.pdf", 10, 1, 1, "p"),
                    new RagDocument.Lifecycle(true))));
    service =
        new RagChatService(
            models,
            new RagChatService.RagRetrieval(
                embeddings, vectorStore, documents, () -> new SupportPolicy(0.7, 5, 1)),
            new TutorInteractionService.ConversationStore(conversations, messages),
            new RagQueryGuardrail(),
            new RagChatService.Bookkeeping(
                mock(AuditRepository.class), idempotency, new ObjectMapper(),
                new RagMetrics(registry)),
            new RagChatService.Timeouts(1000, 1000));
  }

  private RagChatService.Response ask(List<UUID> sources, String pregunta) {
    return service.responder(
        new RagChatService.Request(cohort, UUID.randomUUID(), sources, pregunta, null),
        UUID.randomUUID(),
        new CallerIdentity("practice-service", UUID.randomUUID(), "req-metric", TRACEPARENT));
  }

  private double count(String reason) {
    var counter = registry.find(METRIC).tag("reason", reason).counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  void eachAbstentionIsCountedByReasonAndLoggedWithTheCohortAndTrace(CapturedOutput output) {
    ask(List.of(), "pregunta sin fuente");
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(
            DocumentChunk.nuevo(cohort, documentId, "apunte.pdf", 1, 0, "x").conSimilitud(0.1)));
    ask(List.of(documentId), "pregunta sin respaldo suficiente");
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(
            DocumentChunk.nuevo(cohort, documentId, "apunte.pdf", 1, 0, "x").conSimilitud(0.9)));
    when(models.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any(), any()))
        .thenReturn(
            new ModelInvocationResult("[Fuente: \"apunte.pdf\" | Página 40] dice...", "fake", "m"));
    ask(List.of(documentId), "pregunta con cita inventada por el modelo");

    assertThat(count("blocked_no_source")).isEqualTo(1);
    assertThat(count("insufficient_support")).isEqualTo(1);
    assertThat(count("invalid_citation")).isEqualTo(1);
    assertThat(registry.find(METRIC).meters())
        .allSatisfy(meter -> assertThat(meter.getId().getTags())
            .extracting(tag -> tag.getKey())
            .containsExactly("reason"));
    assertThat(output.getOut())
        .contains("motivo=NO_SOURCE", "motivo=INSUFFICIENT_SUPPORT", cohort.toString(), TRACEPARENT,
            "requestId=req-metric");
  }

  @Test
  void anAnswerWithSupportIsNotAnAbstention() {
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(
            DocumentChunk.nuevo(cohort, documentId, "apunte.pdf", 1, 0, "x").conSimilitud(0.9)));
    when(models.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any(), any()))
        .thenReturn(new ModelInvocationResult("respuesta", "fake", "m"));

    assertThat(ask(List.of(documentId), "pregunta con respaldo").estado()).isEqualTo("OK");
    assertThat(registry.find(METRIC).meters()).isEmpty();
  }

  @Test
  void withoutARegistryNothingIsCountedAndNothingFails() {
    new RagMetrics().recordAbstention(RagMetrics.AbstentionReason.NO_SOURCE);
    assertThat(registry.getMeters()).isEmpty();
  }
}
