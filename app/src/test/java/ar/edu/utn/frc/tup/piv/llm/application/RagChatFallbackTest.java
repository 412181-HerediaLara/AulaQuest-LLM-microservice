package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModalitySelector;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** LLM-EP09-H10 (T12): fallback automático CON IA → SIN IA. Ante un fallo del
 * proveedor (embeddings o modelo) y con el fallback habilitado, el chat
 * responde con el mismo contrato por el camino extractivo (0 tokens) en lugar
 * de devolver {@code UNAVAILABLE}. */
class RagChatFallbackTest {

  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private final VectorStorePort vectorStore = mock(VectorStorePort.class);
  private final LexicalSearchPort lexicalSearch = mock(LexicalSearchPort.class);
  private final RagDocumentRepository documents = mock(RagDocumentRepository.class);
  private final ConversationRepository conversations = mock(ConversationRepository.class);
  private final MessageRepository messages = mock(MessageRepository.class);
  private final AuditRepository audit = mock(AuditRepository.class);
  private final IdempotencyRepository idempotency = mock(IdempotencyRepository.class);
  private static final String TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  private final UUID cohort = UUID.randomUUID();
  private final UUID documentId = UUID.randomUUID();

  /** Selector de modalidad configurable en el test. */
  private static final class Modality implements RagModalitySelector {
    private RagModality modality = RagModality.CON_IA;
    private boolean fallback = true;

    @Override
    public RagModality selected() {
      return modality;
    }

    @Override
    public boolean fallbackEnabled() {
      return fallback;
    }
  }

  private final Modality selector = new Modality();
  private RagChatService service;

  @BeforeEach
  void setUp() {
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    when(conversations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(messages.findByConversationId(any())).thenReturn(List.of());
    when(documents.findActiveByCourse(cohort))
        .thenReturn(
            List.of(
                new RagDocument(
                    new RagDocument.Identity(documentId, cohort, OffsetDateTime.now()),
                    new RagDocument.Metadata("apunte.pdf", 10, 1, 1, "p"),
                    new RagDocument.Lifecycle(true))));
    SupportPolicyPort supportPolicies =
        new SupportPolicyPort() {
          @Override
          public SupportPolicy current() {
            return new SupportPolicy(0.10, 5, 2);
          }
        };
    service =
        new RagChatService(
            models,
            new RagChatService.RagRetrieval(
                embeddings, vectorStore, documents, supportPolicies, lexicalSearch, selector),
            new TutorInteractionService.ConversationStore(conversations, messages),
            new RagQueryGuardrail(),
            new RagChatService.Bookkeeping(audit, idempotency, new ObjectMapper()),
            new RagChatService.Timeouts(1000, 1000));
  }

  private DocumentChunk chunk(String content, double score) {
    return DocumentChunk.nuevo(cohort, documentId, "apunte.pdf", 3, 0, content).conSimilitud(score);
  }

  private RagChatService.Response ask(String pregunta) {
    return service.responder(
        new RagChatService.Request(cohort, UUID.randomUUID(), List.of(documentId), pregunta, null),
        UUID.randomUUID(),
        new CallerIdentity("practice-service", UUID.randomUUID(), "req-1", TRACEPARENT));
  }

  @Test
  void embeddingFailureFallsBackToLexicalExtractiveAnswer() {
    when(embeddings.embed(anyString(), any())).thenThrow(new EmbeddingTimeoutException("t"));
    when(lexicalSearch.searchTopK(any(), anyList(), anyString(), anyInt()))
        .thenReturn(List.of(chunk("evidencia léxica uno", 0.80), chunk("evidencia léxica dos", 0.60)));

    var response = ask("¿cómo se balancea un árbol AVL?");

    assertThat(response.estado()).isEqualTo("OK");
    assertThat(response.tokensGastados()).isZero();
    assertThat(response.respuesta()).contains("evidencia léxica uno");
    assertThat(response.fuentes()).hasSize(2);
    verify(models, never())
        .invokeWithActor(any(), anyString(), anyString(), any(), nullable(CallerIdentity.class));
  }

  @Test
  void providerFailureFallsBackToLexicalExtractiveAnswer() {
    // Una caída del proveedor (incluido onnx-local) no puede devolver 503:
    // degrada por el camino léxico como un timeout.
    when(embeddings.embed(anyString(), any()))
        .thenThrow(
            new ProviderException(
                "PROVIDER_INVOCATION_FAILED",
                "safe",
                null,
                ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE)));
    when(lexicalSearch.searchTopK(any(), anyList(), anyString(), anyInt()))
        .thenReturn(List.of(chunk("evidencia léxica uno", 0.80), chunk("evidencia léxica dos", 0.60)));

    var response = ask("¿cómo se balancea un árbol AVL?");

    assertThat(response.estado()).isEqualTo("OK");
    assertThat(response.tokensGastados()).isZero();
    assertThat(response.respuesta()).contains("evidencia léxica uno");
    assertThat(response.fuentes()).hasSize(2);
    verify(models, never())
        .invokeWithActor(any(), anyString(), anyString(), any(), nullable(CallerIdentity.class));
  }

  @Test
  void anOpenBreakerOnEmbeddingsFallsBackToLexical() {
    when(embeddings.embed(anyString(), any()))
        .thenThrow(new ProviderUnavailableException("circuit breaker abierto"));
    when(lexicalSearch.searchTopK(any(), anyList(), anyString(), anyInt()))
        .thenReturn(List.of(chunk("evidencia léxica uno", 0.80), chunk("evidencia léxica dos", 0.60)));

    var response = ask("¿cómo se balancea un árbol AVL?");

    assertThat(response.estado()).isEqualTo("OK");
    assertThat(response.tokensGastados()).isZero();
    assertThat(response.respuesta()).contains("evidencia léxica uno");
  }

  @Test
  void modelFailureFallsBackToExtractiveOverTheRetrievedEvidence() {
    when(embeddings.embed(anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[4], "fake", "m"));
    when(vectorStore.searchTopK(any(), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunk("evidencia vectorial uno", 0.90), chunk("evidencia vectorial dos", 0.80)));
    when(models.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any()))
        .thenThrow(new ModelTimeoutException("t"));

    var response = ask("¿cómo se rota un AVL?");

    assertThat(response.estado()).isEqualTo("OK");
    assertThat(response.tokensGastados()).isZero();
    assertThat(response.respuesta()).contains("evidencia vectorial uno");
    assertThat(response.fuentes()).hasSize(2);
  }

  @Test
  void withoutFallbackEmbeddingFailureStaysUnavailable() {
    selector.fallback = false;
    when(embeddings.embed(anyString(), any())).thenThrow(new EmbeddingTimeoutException("t"));

    var response = ask("¿qué es un heap?");

    assertThat(response.estado()).isEqualTo("UNAVAILABLE");
    assertThat(response.tokensGastados()).isZero();
    assertThat(response.fuentes()).isEmpty();
    verify(messages, never()).save(any());
  }
}
