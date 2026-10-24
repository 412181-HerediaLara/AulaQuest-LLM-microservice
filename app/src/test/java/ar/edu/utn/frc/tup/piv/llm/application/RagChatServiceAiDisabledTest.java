package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagChatAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagChatDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.InProcessEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagEconomicGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingConfigurationException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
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
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * AC-7: /rag/chat sin IA lanza CourseAiDisabledException (-> 409) sin invocar embedder ni modelo.
 */
class RagChatServiceAiDisabledTest {

  private final UUID cohort = UUID.randomUUID();
  private final UUID documentId = UUID.randomUUID();
  private final CallerIdentity actor =
      new CallerIdentity("practice-service", UUID.randomUUID(), null, null);

  private ModelInvocationService models;
  private EmbeddingInvocationService embeddings;
  private VectorStorePort vectorStore;
  private LexicalSearchPort lexicalSearch;
  private RagChatDocumentQueryPort documents;
  private ConversationRepository conversations;
  private MessageRepository messages;
  private RagChatAuditPort audit;
  private VerificationIdempotencyPort idempotency;
  private SupportPolicyPort supportPolicies;

  @BeforeEach
  void setUp() {
    models = mock(ModelInvocationService.class);
    embeddings = mock(EmbeddingInvocationService.class);
    vectorStore = mock(VectorStorePort.class);
    lexicalSearch = mock(LexicalSearchPort.class);
    documents = mock(RagChatDocumentQueryPort.class);
    conversations = mock(ConversationRepository.class);
    messages = mock(MessageRepository.class);
    audit = mock(RagChatAuditPort.class);
    idempotency = mock(VerificationIdempotencyPort.class);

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

    supportPolicies = () -> new SupportPolicy(0.10, 5, 1);
  }

  private RagChatService createService(CourseAiGuard guard) {
    return createService(guard, () -> RagModality.CON_IA);
  }

  private RagChatService createService(CourseAiGuard guard, RagModalitySelector selector) {
    return createService(guard, selector, null);
  }

  private RagChatService createService(
      CourseAiGuard guard, RagModalitySelector selector, RagEconomicGate finance) {
    RagChatService created = new RagChatService(
        models,
        new RagChatService.RagRetrieval(
            embeddings,
            vectorStore,
            documents,
            supportPolicies,
            lexicalSearch,
            selector),
        new TutorInteractionService.ConversationStore(conversations, messages),
        new RagQueryGuardrail(),
        new RagChatService.Bookkeeping(
            audit, idempotency, new ObjectMapper(), new RagMetrics(), finance),
        new RagChatService.Timeouts(1000, 1000));
    created.setCourseAiGuard(guard);
    return created;
  }

  @Test
  void responderLanzaCourseAiDisabledExceptionConNoAi() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.NO_AI);
    RagChatService service = createService(guard);

    RagChatService.Request request =
        new RagChatService.Request(
            cohort,
            UUID.randomUUID(),
            List.of(documentId),
            "¿Qué es Docker?",
            UUID.randomUUID());

    assertThatThrownBy(() -> service.responder(request, UUID.randomUUID(), actor))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(ex -> {
          CourseAiDisabledException e = (CourseAiDisabledException) ex;
          assertThat(e.courseCohortId()).isEqualTo(cohort);
          assertThat(e.domain()).isEqualTo(AiCallDomain.RAG);
        });

    verify(embeddings, never()).embed(anyString(), any());
    verify(models, never()).invokeWithActor(any(), any(), any(), any(), any(), any());
  }

  @Test
  void responderLanzaCourseAiDisabledExceptionConUnknown() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.UNKNOWN);
    RagChatService service = createService(guard);

    RagChatService.Request request =
        new RagChatService.Request(
            cohort,
            UUID.randomUUID(),
            List.of(documentId),
            "¿Qué es Docker?",
            UUID.randomUUID());

    assertThatThrownBy(() -> service.responder(request, UUID.randomUUID(), actor))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(ex -> {
          CourseAiDisabledException e = (CourseAiDisabledException) ex;
          assertThat(e.courseCohortId()).isEqualTo(cohort);
          assertThat(e.domain()).isEqualTo(AiCallDomain.RAG);
        });

    verify(embeddings, never()).embed(anyString(), any());
    verify(models, never()).invokeWithActor(any(), any(), any(), any(), any(), any());
  }

  @Test
  void responderOperaNormalmenteConAiEnabled() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.AI_ENABLED);
    RagChatService service = createService(guard);

    when(embeddings.embed(anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[768], "provider", "model"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(
            List.of(
                DocumentChunk.of(
                    new DocumentChunk.Identity(UUID.randomUUID(), cohort, documentId),
                    new DocumentChunk.Location("apunte.pdf", 1, 0),
                    new DocumentChunk.Content("Docker es un contenedor", 0.95))));
    when(models.invokeWithActor(any(), any(), any(), any(), any(), any()))
        .thenReturn(new ModelInvocationResult("Respuesta explicativa", "fake-provider", "fake-model", 10, 20));

    RagChatService.Request request =
        new RagChatService.Request(
            cohort,
            UUID.randomUUID(),
            List.of(documentId),
            "¿Qué es Docker?",
            UUID.randomUUID());

    RagChatService.Response response = service.responder(request, UUID.randomUUID(), actor);

    assertThat(response).isNotNull();
    verify(embeddings).embed(anyString(), any());
    verify(models).invokeWithActor(any(), any(), any(), any(), any(), any());
  }

  private CourseAiGuard noAiWithLocalEmbeddings() {
    InProcessEmbeddings inProcess = mock(InProcessEmbeddings.class);
    when(inProcess.forCourse(cohort)).thenReturn(true);
    return new CourseAiGuard(id -> CourseAiMode.NO_AI, id -> CalibrationPermission.DENIED, inProcess);
  }

  private RagChatService.Request docker() {
    return new RagChatService.Request(
        cohort, UUID.randomUUID(), List.of(documentId), "¿Qué es Docker?", UUID.randomUUID());
  }

  private DocumentChunk dockerChunk() {
    return DocumentChunk.of(
        new DocumentChunk.Identity(UUID.randomUUID(), cohort, documentId),
        new DocumentChunk.Location("apunte.pdf", 1, 0),
        new DocumentChunk.Content("Docker es un contenedor", 0.95));
  }

  @Test
  void sinIaConEmbeddingsLocalesRespondeExtractivoSinModelo() {
    RagChatService service = createService(noAiWithLocalEmbeddings());
    when(embeddings.embed(anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[768], InProcessEmbeddings.PROVIDER, "e5"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(List.of(dockerChunk()));

    RagChatService.Response response = service.responder(docker(), UUID.randomUUID(), actor);

    assertThat(response.respuesta()).contains("Docker es un contenedor");
    assertThat(response.fuentes()).isNotEmpty();
    verify(vectorStore).searchTopK(any(), any(), any(), anyInt());
    verify(models, never()).invokeWithActor(any(), any(), any(), any(), any(), any());
  }

  @Test
  void sinIaSiFallaElEmbeddingLocalBuscaPorPalabras() {
    RagChatService service = createService(noAiWithLocalEmbeddings());
    when(embeddings.embed(anyString(), any())).thenThrow(new EmbeddingTimeoutException("lento"));
    when(lexicalSearch.searchTopK(any(), any(), anyString(), anyInt())).thenReturn(List.of(dockerChunk()));

    RagChatService.Response response = service.responder(docker(), UUID.randomUUID(), actor);

    assertThat(response.respuesta()).contains("Docker es un contenedor");
    verify(vectorStore, never()).searchTopK(any(), any(), any(), anyInt());
    verify(models, never()).invokeWithActor(any(), any(), any(), any(), any(), any());
  }

  @Test
  void sinIaConPresupuestoDelGatewayAgotadoBuscaPorPalabras() {
    RagChatService service = createService(noAiWithLocalEmbeddings());
    when(embeddings.embed(anyString(), any()))
        .thenThrow(new BudgetExceededException(ModelFunction.EMBEDDING, "sin cupo"));
    when(lexicalSearch.searchTopK(any(), any(), anyString(), anyInt())).thenReturn(List.of(dockerChunk()));

    RagChatService.Response response = service.responder(docker(), UUID.randomUUID(), actor);

    assertThat(response.respuesta()).contains("Docker es un contenedor");
    verify(vectorStore, never()).searchTopK(any(), any(), any(), anyInt());
    verify(models, never()).invokeWithActor(any(), any(), any(), any(), any(), any());
  }

  @Test
  void sinIaConConfiguracionDeEmbeddingInvalidaBuscaPorPalabras() {
    RagChatService service = createService(noAiWithLocalEmbeddings());
    when(embeddings.embed(anyString(), any()))
        .thenThrow(new EmbeddingConfigurationException("La función embedding no tiene modelo"));
    when(lexicalSearch.searchTopK(any(), any(), anyString(), anyInt())).thenReturn(List.of(dockerChunk()));

    RagChatService.Response response = service.responder(docker(), UUID.randomUUID(), actor);

    assertThat(response.respuesta()).contains("Docker es un contenedor");
    verify(vectorStore, never()).searchTopK(any(), any(), any(), anyInt());
  }

  @Test
  void sinIaConModalidadForzadaSinIaNoVectoriza() {
    RagChatService service =
        createService(noAiWithLocalEmbeddings(), () -> RagModality.SIN_IA);
    when(lexicalSearch.searchTopK(any(), any(), anyString(), anyInt())).thenReturn(List.of(dockerChunk()));

    RagChatService.Response response = service.responder(docker(), UUID.randomUUID(), actor);

    assertThat(response.respuesta()).contains("Docker es un contenedor");
    verify(embeddings, never()).embed(anyString(), any());
    verify(vectorStore, never()).searchTopK(any(), any(), any(), anyInt());
    verify(models, never()).invokeWithActor(any(), any(), any(), any(), any(), any());
  }

  @Test
  void sinIaSiElCursoDejaDeHabilitarElRagDegradaALexico() {
    RagChatService service = createService(noAiWithLocalEmbeddings());
    when(embeddings.embed(anyString(), any()))
        .thenThrow(new CourseAiDisabledException(cohort, AiCallDomain.RAG));
    when(lexicalSearch.searchTopK(any(), any(), anyString(), anyInt())).thenReturn(List.of(dockerChunk()));

    RagChatService.Response response = service.responder(docker(), UUID.randomUUID(), actor);

    assertThat(response.respuesta()).contains("Docker es un contenedor");
    verify(vectorStore, never()).searchTopK(any(), any(), any(), anyInt());
    verify(models, never()).invokeWithActor(any(), any(), any(), any(), any(), any());
  }

  @Test
  void sinIaNoPasaPorLaAdmisionEconomica() {
    RagEconomicGate finance = mock(RagEconomicGate.class);
    when(finance.enabled(cohort)).thenReturn(true);
    RagChatService service =
        createService(noAiWithLocalEmbeddings(), () -> RagModality.CON_IA, finance);
    when(embeddings.embed(anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[768], InProcessEmbeddings.PROVIDER, "e5"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(List.of(dockerChunk()));

    RagChatService.Response response = service.responder(docker(), UUID.randomUUID(), actor);

    assertThat(response.respuesta()).contains("Docker es un contenedor");
    verify(finance, never()).validate(any(), any());
    verify(finance, never()).invoke(any(), any());
  }

  @Test
  void unknownConEmbeddingsLocalesRespondeExtractivoSinModelo() {
    InProcessEmbeddings inProcess = mock(InProcessEmbeddings.class);
    when(inProcess.forCourse(cohort)).thenReturn(true);
    RagChatService service = createService(new CourseAiGuard(
        id -> CourseAiMode.UNKNOWN, id -> CalibrationPermission.DENIED, inProcess));
    when(embeddings.embed(anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[768], InProcessEmbeddings.PROVIDER, "e5"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(List.of(dockerChunk()));

    RagChatService.Response response = service.responder(docker(), UUID.randomUUID(), actor);

    assertThat(response.respuesta()).contains("Docker es un contenedor");
    verify(models, never()).invokeWithActor(any(), any(), any(), any(), any(), any());
  }

  @Test
  void unknownConEmbeddingsExternosSigueBloqueado() {
    InProcessEmbeddings inProcess = mock(InProcessEmbeddings.class);
    when(inProcess.forCourse(cohort)).thenReturn(false);
    RagChatService service = createService(new CourseAiGuard(
        id -> CourseAiMode.UNKNOWN, id -> CalibrationPermission.DENIED, inProcess));

    assertThatThrownBy(() -> service.responder(docker(), UUID.randomUUID(), actor))
        .isInstanceOf(CourseAiDisabledException.class);

    verify(embeddings, never()).embed(anyString(), any());
    verify(models, never()).invokeWithActor(any(), any(), any(), any(), any(), any());
  }
}
