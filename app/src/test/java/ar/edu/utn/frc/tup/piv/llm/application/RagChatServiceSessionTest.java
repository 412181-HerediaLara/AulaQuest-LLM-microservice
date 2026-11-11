package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.MessageRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderSessionScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RagChatServiceSessionTest {
  private final CallerIdentity actor =
      new CallerIdentity("practice-service", UUID.randomUUID(), "req-1", null);

  @Test
  void everyTutorTurnOfAConversationCarriesTheSameStableSession() throws InterruptedException {
    UUID docId = UUID.randomUUID();
    var seen = new ArrayList<String>();
    var models = mock(ModelInvocationService.class);
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenAnswer(
            invocation -> {
              seen.add(ProviderSessionScope.current());
              return new ModelInvocationResult("respuesta", "fake", "fake-socratic-v1");
            });
    var conversations = mock(ConversationRepository.class);
    when(conversations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    var service = service(models, docId, conversations);
    UUID cohort = UUID.randomUUID();
    UUID learner = UUID.randomUUID();

    // sin conversacionId: la conversación recién creada también lleva sesión
    var first =
        service.responder(
            new RagChatService.Request(cohort, learner, List.of(docId), "¿qué es Docker?", null),
            UUID.randomUUID(),
            actor);
    var created = org.mockito.Mockito.mockingDetails(conversations).getInvocations().stream()
        .filter(i -> "save".equals(i.getMethod().getName()))
        .map(i -> (ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation) i.getArgument(0))
        .findFirst()
        .orElseThrow();
    when(conversations.findById(created.id())).thenReturn(Optional.of(created));
    Thread.sleep(1300); // supera el cooldown anti-flood de 1200 ms
    var second =
        service.responder(
            new RagChatService.Request(
                cohort, learner, List.of(docId), "¿y las imágenes?", created.id()),
            UUID.randomUUID(),
            actor);

    assertThat(first).isNotNull();
    assertThat(second).isNotNull();
    assertThat(seen).hasSize(2).doesNotContainNull();
    assertThat(seen.get(0)).isEqualTo(seen.get(1));
    assertThat(ProviderSessionScope.current()).isNull();
  }

  private RagChatService service(
      ModelInvocationService models, UUID docId, ConversationRepository conversations) {
    var documents = mock(RagDocumentRepository.class);
    var document =
        new RagDocument(
            new RagDocument.Identity(docId, UUID.randomUUID(), OffsetDateTime.now()),
            new RagDocument.Metadata("Docker_UTN.pdf", 1000, 10, 5, "preview"),
            new RagDocument.Lifecycle(true));
    when(documents.findActiveByCourse(any())).thenReturn(List.of(document));
    when(documents.findById(docId)).thenReturn(Optional.of(document));
    var messages = mock(MessageRepository.class);
    when(messages.findByConversationId(any())).thenReturn(List.of());
    var vectorStore = mock(VectorStorePort.class);
    when(vectorStore.searchTopK(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt()))
        .thenReturn(
            List.of(
                DocumentChunk.nuevo(
                        UUID.randomUUID(), UUID.randomUUID(), "material.pdf", 1, 0, "contenido del material")
                    .conSimilitud(0.9)));
    var embeddings = mock(EmbeddingInvocationService.class);
    when(embeddings.embed(anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
    var idempotency = mock(IdempotencyRepository.class);
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    return new RagChatService(
        models,
        new RagChatService.RagRetrieval(
            embeddings, vectorStore, documents, () -> new SupportPolicy(-1, 8, 1)),
        new TutorInteractionService.ConversationStore(conversations, messages),
        new RagQueryGuardrail(),
        new RagChatService.Bookkeeping(mock(AuditRepository.class), idempotency, new ObjectMapper()),
        new RagChatService.Timeouts(1000, 1000));
  }
}
