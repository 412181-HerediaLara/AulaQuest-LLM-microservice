package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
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
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** LLM-EP09-H10 (T8–T11): en modo SIN IA el chat recupera por el índice léxico
 * y responde de forma extractiva, sin vectorizar la pregunta ni invocar al
 * modelo, con el mismo contrato de respuesta y 0 tokens. */
class RagChatSinIaTest {

  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private final VectorStorePort vectorStore = mock(VectorStorePort.class);
  private final LexicalSearchPort lexicalSearch = mock(LexicalSearchPort.class);
  private final RagDocumentRepository documents = mock(RagDocumentRepository.class);
  private final ConversationRepository conversations = mock(ConversationRepository.class);
  private final MessageRepository messages = mock(MessageRepository.class);
  private final AuditRepository audit = mock(AuditRepository.class);
  private final IdempotencyRepository idempotency = mock(IdempotencyRepository.class);
  private final AtomicReference<SupportPolicy> policy =
      new AtomicReference<>(new SupportPolicy(0.10, 5, 2));
  private static final String TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  private final UUID cohort = UUID.randomUUID();
  private final UUID documentId = UUID.randomUUID();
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
    service = serviceFor(RagModality.SIN_IA);
  }

  /** Construye el servicio con la modalidad forzada indicada y el curso actual.
   * @param modality modalidad que devuelve el selector
   * @return el servicio listo para responder */
  private RagChatService serviceFor(RagModality modality) {
    SupportPolicyPort supportPolicies =
        new SupportPolicyPort() {
          @Override
          public SupportPolicy current() {
            return policy.get();
          }
        };
    return new RagChatService(
        models,
        new RagChatService.RagRetrieval(
            embeddings,
            vectorStore,
            documents,
            supportPolicies,
            lexicalSearch,
            () -> modality),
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
  void answersExtractivelyWithoutEmbeddingOrModel() {
    when(lexicalSearch.searchTopK(any(), anyList(), anyString(), anyInt()))
        .thenReturn(List.of(chunk("El árbol AVL se balancea con rotaciones.", 0.80),
            chunk("Una rotación doble corrige el desbalance.", 0.60)));

    var response = ask("¿cómo se balancea un árbol AVL?");

    assertThat(response.estado()).isEqualTo("OK");
    assertThat(response.tokensGastados()).isZero();
    assertThat(response.cached()).isFalse();
    assertThat(response.respuesta())
        .contains("El árbol AVL se balancea con rotaciones.")
        .contains("apunte.pdf · pág. 3");
    assertThat(response.fuentes())
        .extracting(RagChatService.SourceCitation::textoExtracto)
        .containsExactly("El árbol AVL se balancea con rotaciones.", "Una rotación doble corrige el desbalance.");
    verify(embeddings, never()).embed(anyString(), any());
    verify(models, never()).invokeTutorWithActor(anyString(), anyString(), any(), any(), any());
    verify(lexicalSearch).searchTopK(eq(cohort), eq(List.of(documentId)), anyString(), eq(5));
    verify(vectorStore, never()).searchTopK(any(), anyList(), any(), anyInt());
  }

  @Test
  void anInProcessEmbeddingFailureDegradesToLexicalInsteadOfFailing() {
    // Cohorte IN_PROCESS con el camino vectorial habilitado: si onnx cae, la
    // respuesta sigue siendo 200 con recuperación léxica.
    service = serviceFor(RagModality.CON_IA);
    CourseAiGuard guard = mock(CourseAiGuard.class);
    when(guard.ragAccess(cohort)).thenReturn(CourseAiGuard.RagAccess.IN_PROCESS);
    service.setCourseAiGuard(guard);
    when(embeddings.embed(anyString(), any()))
        .thenThrow(
            new ProviderException(
                "PROVIDER_INVOCATION_FAILED",
                "safe",
                null,
                ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE)));
    when(lexicalSearch.searchTopK(any(), anyList(), anyString(), anyInt()))
        .thenReturn(
            List.of(
                chunk("El árbol AVL se balancea con rotaciones.", 0.80),
                chunk("Una rotación doble corrige el desbalance.", 0.60)));

    var response = ask("¿cómo se balancea un árbol AVL?");

    assertThat(response.estado()).isEqualTo("OK");
    assertThat(response.tokensGastados()).isZero();
    assertThat(response.respuesta()).contains("El árbol AVL se balancea con rotaciones.");
    verify(embeddings).embed(anyString(), any());
    verify(models, never()).invokeWithActor(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void abstainsWhenTheLexicalEvidenceIsInsufficient() {
    when(lexicalSearch.searchTopK(any(), anyList(), anyString(), anyInt()))
        .thenReturn(List.of(chunk("apenas relevante", 0.05)));

    var response = ask("¿qué es un heap binario?");

    assertThat(response.estado()).isEqualTo(RagChatService.ESTADO_SIN_RESPALDO);
    assertThat(response.tokensGastados()).isZero();
    assertThat(response.fuentes()).isEmpty();
    verify(embeddings, never()).embed(anyString(), any());
    verify(models, never()).invokeTutorWithActor(anyString(), anyString(), any(), any(), any());
  }
}
