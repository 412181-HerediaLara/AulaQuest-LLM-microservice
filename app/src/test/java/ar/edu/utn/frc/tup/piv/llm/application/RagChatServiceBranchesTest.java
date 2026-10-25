package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationServiceTestFactory;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.MessageRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

class RagChatServiceBranchesTest {
  private static final String Q = "¿qué es Docker y en qué se diferencia de una VM?";
  private final ObjectMapper mapper = new ObjectMapper();
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private final VectorStorePort vectorStore = mock(VectorStorePort.class);
  private final RagDocumentRepository documents = mock(RagDocumentRepository.class);
  private final ConversationRepository conversations = mock(ConversationRepository.class);
  private final MessageRepository messages = mock(MessageRepository.class);
  private final AuditRepository audit = mock(AuditRepository.class);
  private final IdempotencyRepository idempotency = mock(IdempotencyRepository.class);
  private RagChatService service;
  private UUID cohort = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    when(conversations.save(any())).thenAnswer(i -> i.getArgument(0));
    when(messages.findByConversationId(any())).thenReturn(List.of());
    when(embeddings.embed(anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[4], "fake", "m"));
    setModels(models);
  }

  private void setModels(ModelInvocationService invocationService) {
    service =
        new RagChatService(
            invocationService,
            new RagChatService.RagRetrieval(
            embeddings, vectorStore, documents,
            () -> new ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy(-1, 8, 1)),
            new TutorInteractionService.ConversationStore(conversations, messages),
            new RagQueryGuardrail(),
            new RagChatService.Bookkeeping(audit, idempotency, mapper),
            new RagChatService.Timeouts(1000, 1000));
  }

  private CallerIdentity actor() {
    return new CallerIdentity("practice-service", UUID.randomUUID(), "r", null);
  }

  private RagDocument doc(UUID id, String name) {
    var d =
        new RagDocument(
            new RagDocument.Identity(id, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata(name, 10, 1, 1, "p"),
            new RagDocument.Lifecycle(true));
    when(documents.findById(id)).thenReturn(Optional.of(d));
    return d;
  }

  private void activeDocs(RagDocument... ds) {
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(ds));
  }

  private RagChatService.Request req(List<UUID> ids, UUID conv) {
    return new RagChatService.Request(cohort, UUID.randomUUID(), ids, Q, conv);
  }

  @Test
  void nullDocumentIdsAreTreatedAsNoSource() {
    var r = service.responder(req(null, null), UUID.randomUUID(), actor());
    assertThat(r.estado()).isEqualTo("BLOCKED_NO_SOURCE");
    assertThat(r.fuentes()).isEmpty();
    verify(idempotency).complete(eq("rag.chat"), any(), any(), any(), any());
  }

  @Test
  void embeddingTimeoutYieldsUnavailableAndNothingPersisted() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    when(embeddings.embed(anyString(), any())).thenThrow(new EmbeddingTimeoutException("t"));
    var r = service.responder(req(List.of(id), null), UUID.randomUUID(), actor());
    assertThat(r.estado()).isEqualTo("UNAVAILABLE");
    assertThat(r.mensajeValidacion()).isNull();
    verify(messages, never()).save(any());
    verify(models, never()).invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class));
  }

  @Test
  void providerFailureYieldsUnavailableInsteadOfAnError() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    when(embeddings.embed(anyString(), any()))
        .thenThrow(
            new ProviderException(
                "PROVIDER_INVOCATION_FAILED",
                "safe",
                null,
                ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE)));

    var r = service.responder(req(List.of(id), UUID.randomUUID()), UUID.randomUUID(), actor());

    assertThat(r.estado()).isEqualTo("UNAVAILABLE");
    verify(messages, never()).save(any());
    verify(models, never())
        .invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class));
  }

  @Test
  void anOpenBreakerOnEmbeddingsYieldsUnavailableWithoutFallback() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    when(embeddings.embed(anyString(), any()))
        .thenThrow(new ProviderUnavailableException("circuit breaker abierto"));

    var r = service.responder(req(List.of(id), UUID.randomUUID()), UUID.randomUUID(), actor());

    assertThat(r.estado()).isEqualTo("UNAVAILABLE");
    verify(messages, never()).save(any());
  }

  @Test
  void invalidEmbeddingYieldsUnavailable() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    when(embeddings.embed(anyString(), any())).thenThrow(new InvalidEmbeddingException("bad"));
    var r = service.responder(req(List.of(id), UUID.randomUUID()), UUID.randomUUID(), actor());
    assertThat(r.estado()).isEqualTo("UNAVAILABLE");
    assertThat(r.conversacionId()).isNotNull();
  }

  @Test
  void modelTimeoutYieldsUnavailableAnswerButStillPersistsBothMessages() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenThrow(new ModelTimeoutException("t"));
    var r = service.responder(req(List.of(id), null), UUID.randomUUID(), actor());
    assertThat(r.estado()).isEqualTo("UNAVAILABLE");
    assertThat(r.mensajeValidacion()).isNull();
    // Las citas salen de la búsqueda, antes de invocar al modelo: con respaldo se devuelven aunque
    // el tutor no responda (antes la lista vacía venía de una búsqueda vacía, no del timeout).
    assertThat(r.fuentes()).hasSize(1);
    verify(messages, org.mockito.Mockito.times(2)).save(any(Message.class));
    ArgumentCaptor<String> details = ArgumentCaptor.forClass(String.class);
    verify(audit).record(eq("rag.chat"), eq("rag-interaction"), any(), any(), details.capture());
    assertThat(details.getValue()).contains("\"estado\":\"UNAVAILABLE\"");
  }

  @Test
  void invalidModelResponseYieldsUnavailable() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenThrow(new InvalidModelResponseException("x"));
    assertThat(service.responder(req(List.of(id), null), UUID.randomUUID(), actor()).estado())
        .isEqualTo("UNAVAILABLE");
  }

  @Test
  void exhaustedTutorCandidatesYieldUnavailable() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenThrow(new ProviderException("PROVIDER_INVOCATION_FAILED", "safe", null,
            ProviderFailure.http(503)));

    assertThat(service.responder(req(List.of(id), null), UUID.randomUUID(), actor()).estado())
        .isEqualTo("UNAVAILABLE");
  }

  @Test
  void controlledTutorFailureLogsOnlyItsType() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenThrow(new ProviderException("PROVIDER_INVOCATION_FAILED", "private-detail", null,
            ProviderFailure.http(503)));
    var logger = (Logger) LoggerFactory.getLogger(RagChatService.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      assertThat(service.responder(req(List.of(id), null), UUID.randomUUID(), actor()).estado())
          .isEqualTo("UNAVAILABLE");
      assertThat(appender.list).singleElement().satisfies(event ->
          assertThat(event.getFormattedMessage())
              .contains("ProviderException")
              .doesNotContain("private-detail"));
    } finally {
      logger.detachAppender(appender);
      appender.stop();
    }
  }

  @Test
  void exhaustedTutorBudgetYieldsUnavailable() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenThrow(new BudgetExceededException(ModelFunction.TUTOR, "safe"));

    assertThat(service.responder(req(List.of(id), null), UUID.randomUUID(), actor()).estado())
        .isEqualTo("UNAVAILABLE");
  }

  @Test
  void disabledTutorConfigurationYieldsUnavailable() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.findConfiguration(ModelFunction.TUTOR)).thenReturn(Optional.of(
        new FunctionModelConfiguration(UUID.randomUUID(), false)));
    setModels(ModelInvocationServiceTestFactory.create(configs, mock(ModelDeploymentRepository.class),
        mock(ModelInvocationPort.class)));

    assertThat(service.responder(req(List.of(id), null), UUID.randomUUID(), actor()).estado())
        .isEqualTo("UNAVAILABLE");
  }

  @Test
  void missingTutorConfigurationYieldsUnavailable() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.findConfiguration(ModelFunction.TUTOR)).thenReturn(Optional.empty());
    setModels(ModelInvocationServiceTestFactory.create(configs, mock(ModelDeploymentRepository.class),
        mock(ModelInvocationPort.class)));

    assertThat(service.responder(req(List.of(id), null), UUID.randomUUID(), actor()).estado())
        .isEqualTo("UNAVAILABLE");
  }

  @Test
  void unexpectedModelFailureIsNotTranslatedAsUnavailable() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenThrow(new UnsupportedOperationException("unexpected"));

    assertThatThrownBy(() -> service.responder(req(List.of(id), null), UUID.randomUUID(), actor()))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void multipleSourcesCreateAMultiSourceConversationAndDeduplicateIds() {
    UUID a = UUID.randomUUID(), b = UUID.randomUUID(), foreign = UUID.randomUUID();
    activeDocs(doc(a, "a.pdf"), doc(b, "b.pdf"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenReturn(new ModelInvocationResult("ok", "p", "m"));

    var r = service.responder(req(List.of(a, b, a, foreign), null), UUID.randomUUID(), actor());

    assertThat(r.estado()).isEqualTo("OK");
    assertThat(r.mensajeValidacion()).contains("2 fuente(s)");
    ArgumentCaptor<Conversation> conv = ArgumentCaptor.forClass(Conversation.class);
    verify(conversations).save(conv.capture());
    assertThat(conv.getValue().titulo()).isEqualTo("Tutoría Multi-Fuente (2 fuentes)");
    ArgumentCaptor<List<UUID>> searched = ArgumentCaptor.forClass(List.class);
    verify(vectorStore).searchTopK(eq(cohort), searched.capture(), any(), eq(8));
    assertThat(searched.getValue()).containsExactly(a, b);
  }

  @Test
  void singleSourceConversationIsTitledWithTheFileName() {
    UUID a = UUID.randomUUID();
    activeDocs(doc(a, "docker.pdf"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenReturn(new ModelInvocationResult("ok", "p", "m"));
    service.responder(req(List.of(a), null), UUID.randomUUID(), actor());
    ArgumentCaptor<Conversation> conv = ArgumentCaptor.forClass(Conversation.class);
    verify(conversations).save(conv.capture());
    assertThat(conv.getValue().titulo()).isEqualTo("Tutoría: docker.pdf");
  }

  @Test
  void singleSourceWithoutLookupFallsBackToGenericTitle() {
    UUID a = UUID.randomUUID();
    var d =
        new RagDocument(
            new RagDocument.Identity(a, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("x.pdf", 1, 1, 1, "p"),
            new RagDocument.Lifecycle(true));
    activeDocs(d);
    when(documents.findById(a)).thenReturn(Optional.empty());
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenReturn(new ModelInvocationResult("ok", "p", "m"));
    service.responder(req(List.of(a), null), UUID.randomUUID(), actor());
    ArgumentCaptor<Conversation> conv = ArgumentCaptor.forClass(Conversation.class);
    verify(conversations).save(conv.capture());
    assertThat(conv.getValue().titulo()).isEqualTo("Tutoría RAG");
  }

  @Test
  void existingConversationIsReusedAndRecentHistoryIsLimitedToFourMessagesInThePrompt() {
    UUID a = UUID.randomUUID();
    activeDocs(doc(a, "a.pdf"));
    UUID convId = UUID.randomUUID();
    var existing =
        new Conversation(
            new Conversation.Identity(convId, cohort, UUID.randomUUID(), null),
            new Conversation.Details("t", Conversation.ESTADO_ABIERTA, OffsetDateTime.now()));
    when(conversations.findById(convId)).thenReturn(Optional.of(existing));
    List<Message> hist = new ArrayList<>();
    for (int i = 0; i < 6; i++)
      hist.add(
          Message.de(convId, i % 2 == 0 ? Message.ROL_ALUMNO : Message.ROL_TUTOR, "mensaje-" + i));
    when(messages.findByConversationId(convId)).thenReturn(hist);
    String longContent = "z".repeat(300);
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(
            List.of(
                DocumentChunk.of(
                    new DocumentChunk.Identity(java.util.UUID.randomUUID(), UUID.randomUUID(), a),
                    new DocumentChunk.Location(null, 3, 1),
                    new DocumentChunk.Content(longContent, 0.5))));
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenReturn(new ModelInvocationResult("resp", "p", "m"));

    var ownRequest = new RagChatService.Request(cohort, existing.learnerId(), List.of(a), Q, convId);
    var r = service.responder(ownRequest, UUID.randomUUID(), actor());

    assertThat(r.conversacionId()).isEqualTo(convId);
    verify(conversations, never()).save(any());
    ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
    verify(models).invokeTutorWithActor(anyString(), prompt.capture(), any(), any(), nullable(CallerIdentity.class));
    assertThat(prompt.getValue())
        .doesNotContain("mensaje-0")
        .doesNotContain("mensaje-1")
        .contains("mensaje-2")
        .contains("mensaje-5")
        .contains(Q)
        .contains("Documento");
    assertThat(r.fuentes()).hasSize(1);
    assertThat(r.fuentes().get(0).documentName()).isEqualTo("Documento");
    assertThat(r.fuentes().get(0).textoExtracto()).hasSize(183).endsWith("...");
  }

  @Test
  void unknownConversationIdCreatesANewConversation() {
    UUID a = UUID.randomUUID();
    activeDocs(doc(a, "a.pdf"));
    UUID missing = UUID.randomUUID();
    when(conversations.findById(missing)).thenReturn(Optional.empty());
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenReturn(new ModelInvocationResult("ok", "p", "m"));
    var r = service.responder(req(List.of(a), missing), UUID.randomUUID(), actor());
    verify(conversations).save(any());
    assertThat(r.conversacionId()).isNotEqualTo(missing).isNotNull();
  }

  @Test
  void onlyTheTopFourChunksAreCitedButAllReachThePrompt() {
    UUID a = UUID.randomUUID();
    activeDocs(doc(a, "a.pdf"));
    List<DocumentChunk> chunks = new ArrayList<>();
    for (int i = 0; i < 6; i++)
      chunks.add(
          DocumentChunk.of(
              new DocumentChunk.Identity(java.util.UUID.randomUUID(), UUID.randomUUID(), a),
              new DocumentChunk.Location("a.pdf", i + 1, i),
              new DocumentChunk.Content("contenido" + i, 0.9 - i * 0.1)));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(chunks);
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenReturn(new ModelInvocationResult("resp", "p", "m"));
    var r = service.responder(req(List.of(a), null), UUID.randomUUID(), actor());
    assertThat(r.fuentes()).hasSize(4);
    assertThat(r.tokensGastados()).isPositive();
    ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
    verify(models).invokeTutorWithActor(anyString(), prompt.capture(), any(), any(), nullable(CallerIdentity.class));
    assertThat(prompt.getValue()).contains("contenido5");
  }

  @Test
  void nullChunkContentIsCitedAsEmptyExcerpt() {
    UUID a = UUID.randomUUID();
    activeDocs(doc(a, "a.pdf"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(
            List.of(
                DocumentChunk.of(
                    new DocumentChunk.Identity(java.util.UUID.randomUUID(), UUID.randomUUID(), a),
                    new DocumentChunk.Location("a.pdf", 1, 0),
                    new DocumentChunk.Content(null, 0.1))));
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenReturn(new ModelInvocationResult("resp", "p", "m"));
    var r = service.responder(req(List.of(a), null), UUID.randomUUID(), actor());
    assertThat(r.fuentes().get(0).textoExtracto()).isEmpty();
  }

  @Test
  void unreadableReplayPayloadRaisesIllegalState() {
    ObjectNode bad = mapper.createObjectNode();
    bad.put("tokensGastados", "no-es-un-numero");
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.of(bad));
    assertThatThrownBy(
            () ->
                service.responder(
                    req(List.of(UUID.randomUUID()), null), UUID.randomUUID(), actor()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("idempotente");
  }

  @Test
  void replayHashIgnoresDocumentOrderButNullDocumentsAreSupported() {
    // el request sin documentIds tiene hash estable; se completa y se devuelve BLOCKED_NO_SOURCE
    var r1 = service.responder(req(null, null), UUID.randomUUID(), actor());
    var r2 = service.responder(req(List.of(), null), UUID.randomUUID(), actor());
    assertThat(r1.respuesta()).isEqualTo(r2.respuesta());
  }

  /** Desde LLM-EP09-H04 una búsqueda vacía se abstiene antes del modelo; los tests que prueban otra
   * cosa (timeout, títulos, conversación, anti-flood) necesitan al menos un fragmento con respaldo. */
  private static List<ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk> unFragmentoConRespaldo() {
    return List.of(
        ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk.nuevo(
                UUID.randomUUID(), UUID.randomUUID(), "material.pdf", 1, 0, "contenido del material")
            .conSimilitud(0.9));
  }

  @Test
  void conversationalAnswerCannotPopulateTheSharedQuestionCache() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    var request = req(List.of(id), UUID.randomUUID());
    var conversation = new Conversation(
        new Conversation.Identity(request.conversacionId(), cohort, request.learnerId(), null),
        new Conversation.Details("t", Conversation.ESTADO_ABIERTA, OffsetDateTime.now()));
    when(conversations.findById(request.conversacionId())).thenReturn(Optional.of(conversation));
    when(messages.findByConversationId(conversation.id()))
        .thenReturn(List.of(Message.de(conversation.id(), Message.ROL_ALUMNO, "contexto privado")));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenReturn(new ModelInvocationResult("respuesta privada", "p", "m"))
        .thenReturn(new ModelInvocationResult("respuesta pública", "p", "m"));
    var first = service.responder(request, UUID.randomUUID(), actor());
    var next = service.responder(req(List.of(id), null), UUID.randomUUID(), actor());
    assertThat(first.respuesta()).isEqualTo("respuesta privada");
    assertThat(next.cached()).isFalse();
    assertThat(next.respuesta()).isEqualTo("respuesta pública");
  }

  @Test
  void aCachedAnswerKeepsEachStudentInTheirOwnConversation() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenReturn(new ModelInvocationResult("respuesta", "p", "m"));

    // Mismo curso, mismas fuentes y misma pregunta; distinto alumno.
    var primera = service.responder(req(List.of(id), null), UUID.randomUUID(), actor());
    var segunda = service.responder(req(List.of(id), null), UUID.randomUUID(), actor());

    assertThat(primera.cached()).isFalse();
    // La segunda sí reutiliza el texto (0 tokens)…
    assertThat(segunda.cached()).isTrue();
    assertThat(segunda.tokensGastados()).isZero();
    assertThat(segunda.respuesta()).isEqualTo(primera.respuesta());
    // …pero nunca la conversación del primero.
    assertThat(segunda.conversacionId()).isNotEqualTo(primera.conversacionId());
    // Y el intercambio queda en la conversación del segundo (2 mensajes por consulta).
    verify(messages, org.mockito.Mockito.times(4)).save(any(Message.class));
  }

  @Test
  void aNullRequestIsRejectedWithAClearReason() {
    assertThatThrownBy(() -> service.responder(null, UUID.randomUUID(), actor()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("consulta");
  }

  @Test
  void aCacheHitStillAnswersWhenTheHistoryCannotBePersisted() {
    UUID id = UUID.randomUUID();
    activeDocs(doc(id, "a.pdf"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(unFragmentoConRespaldo());
    when(models.invokeTutorWithActor(anyString(), anyString(), any(), any(), nullable(CallerIdentity.class)))
        .thenReturn(new ModelInvocationResult("respuesta", "p", "m"));
    var primera = service.responder(req(List.of(id), null), UUID.randomUUID(), actor());

    // La base se cae justo cuando llega el segundo alumno.
    org.mockito.Mockito.doThrow(
            new org.springframework.dao.DataAccessResourceFailureException("db caída"))
        .when(messages).save(any(Message.class));

    var segunda = service.responder(req(List.of(id), null), UUID.randomUUID(), actor());

    // El hit no se convierte en 500: se responde el texto cacheado y no se
    // inventa una conversación (queda sin id, que es lo que pidió el alumno).
    assertThat(segunda.cached()).isTrue();
    assertThat(segunda.estado()).isEqualTo("OK");
    assertThat(segunda.respuesta()).isEqualTo(primera.respuesta());
    assertThat(segunda.conversacionId()).isNull();
  }
}
