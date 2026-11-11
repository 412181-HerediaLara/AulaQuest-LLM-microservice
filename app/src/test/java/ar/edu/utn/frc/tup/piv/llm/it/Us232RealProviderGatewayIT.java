package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationEvaluationRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCaseResultPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunProgressPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetCasesPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.MessageRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallRecord;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.Outcome;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationRun;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class Us232RealProviderGatewayIT extends AbstractIntegrationIT {
  private static final Pattern PROFILE_HASH_PATTERN =
      Pattern.compile("\\\"profileHash\\\":\\\"([0-9a-f]{64})\\\"");
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(true, true, true, true, true, true, false, true, false);

  @Autowired ModelInvocationService models;
  @Autowired ProviderCredentialRepository credentials;
  @Autowired GatewayUsageLog usageLog;
  @Autowired ObjectMapper mapper;

  HttpServer server;
  AtomicInteger calls;

  @BeforeEach
  void startOpenAiCompatibleServer() throws Exception {
    calls = new AtomicInteger();
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/chat/completions", this::chat);
    server.start();
  }

  @AfterEach
  void stopOpenAiCompatibleServer() {
    server.stop(0);
  }

  @Test
  void validOpenAiCompatibleDeploymentTraversesTheRuntimeGatewayAndPassesTutorSchema() {
    assignTutorToOpenAiCompatible("us232-valid", "{\"apiKey\":\"sk-local-us232\"}");

    var result = models.invoke(ModelFunction.TUTOR, "system", "¿Cómo empiezo?", Duration.ofSeconds(2));

    assertThat(result.provider()).isEqualTo("openai-compatible");
    assertThat(result.model()).isEqualTo("us232-valid");
    assertThat(result.text()).contains("Pensá primero en el caso mínimo");
    assertThat(calls).hasValue(1);
    CallRecord record = onlyRecordFor("us232-valid");
    assertThat(record.outcome()).isEqualTo(Outcome.OK);
    assertThat(record.attempts()).isEqualTo(1);
  }

  @Test
  void invalidTutorTextFromOpenAiCompatibleProviderIsRejectedWithoutRetry() {
    assignTutorToOpenAiCompatible("us232-invalid", "{\"apiKey\":\"sk-local-us232\"}");

    assertThatThrownBy(() -> models.invoke(ModelFunction.TUTOR, "system", "¿Cómo empiezo?", Duration.ofSeconds(2)))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("vacía");

    assertThat(calls).hasValue(1);
    CallRecord record = onlyRecordFor("us232-invalid");
    assertThat(record.outcome()).isEqualTo(Outcome.INVALID_RESPONSE);
    assertThat(record.attempts()).isEqualTo(1);
    assertThat(recordsFor("us232-invalid"))
        .extracting(CallRecord::outcome)
        .doesNotContain(Outcome.OK, Outcome.TIMEOUT);
  }

  @Test
  void slowOpenAiCompatibleProviderTimesOutAndDoesNotBecomeALateSuccess() throws Exception {
    assignTutorToOpenAiCompatible("us232-slow", "{\"apiKey\":\"sk-local-us232\"}");

    assertThatThrownBy(() -> models.invoke(ModelFunction.TUTOR, "system", "¿Cómo empiezo?", Duration.ofMillis(50)))
        .isInstanceOf(ModelTimeoutException.class)
        .hasMessageContaining("timeout");

    CallRecord record = onlyRecordFor("us232-slow");
    assertThat(record.outcome()).isEqualTo(Outcome.TIMEOUT);
    assertThat(record.attempts()).isGreaterThanOrEqualTo(1);

    Thread.sleep(350);
    assertThat(recordsFor("us232-slow")).extracting(CallRecord::outcome).doesNotContain(Outcome.OK);
  }

  @Test
  void missingApiKeyFailsExplicitlyWithoutRetryOrFallback() {
    assignTutorToOpenAiCompatible("us232-missing-key", "{}");

    assertThatThrownBy(() -> models.invoke(ModelFunction.TUTOR, "system", "¿Cómo empiezo?", Duration.ofSeconds(2)))
        .isInstanceOf(ProviderException.class)
        .hasMessage("El proveedor no pudo completar la operación");

    assertThat(calls).hasValue(0);
    CallRecord record = onlyRecordFor("us232-missing-key");
    assertThat(record.provider()).isEqualTo("openai-compatible");
    assertThat(record.outcome()).isEqualTo(Outcome.PROVIDER_ERROR);
    assertThat(record.attempts()).isEqualTo(1);
    assertThat(recordsFor("us232-missing-key")).extracting(CallRecord::outcome).doesNotContain(Outcome.OK);
  }

  @Test
  void functionAssignmentSwitchesBetweenFakeAndRealProviderWithoutRestart() {
    seedFakeFunctionAssignment("tutor", "fake-tutor-valid");
    var fake = models.invoke(ModelFunction.TUTOR, "system", "¿Cómo empiezo?", Duration.ofSeconds(1));
    assertThat(fake.provider()).isEqualTo("fake");

    assignTutorToOpenAiCompatible("us232-switch-real", "{\"apiKey\":\"sk-local-us232\"}");
    var real = models.invoke(ModelFunction.TUTOR, "system", "¿Cómo empiezo?", Duration.ofSeconds(2));
    assertThat(real.provider()).isEqualTo("openai-compatible");
    assertThat(real.model()).isEqualTo("us232-switch-real");

    seedFakeFunctionAssignment("tutor", "fake-tutor-valid");
    var backToFake = models.invoke(ModelFunction.TUTOR, "system", "¿Cómo empiezo?", Duration.ofSeconds(1));
    assertThat(backToFake.provider()).isEqualTo("fake");
  }

  @Test
  void tutorConsumerReachesOpenAiCompatibleProviderThroughModelInvocationService() {
    assignTutorToOpenAiCompatible("us232-consumer-tutor", "{\"apiKey\":\"sk-local-us232\"}");
    var idempotency = org.mockito.Mockito.mock(IdempotencyRepository.class);
    org.mockito.Mockito.when(idempotency.replay(org.mockito.ArgumentMatchers.anyString(),
        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString()))
        .thenReturn(Optional.empty());
    var conversations = org.mockito.Mockito.mock(ConversationRepository.class);
    org.mockito.Mockito.when(conversations.save(org.mockito.ArgumentMatchers.any()))
        .thenAnswer(invocation -> invocation.getArgument(0));
    var messages = org.mockito.Mockito.mock(MessageRepository.class);
    org.mockito.Mockito.when(messages.findByConversationId(org.mockito.ArgumentMatchers.any())).thenReturn(List.of());
    var service =
        new TutorInteractionService(
            models,
            new TutorInteractionService.Bookkeeping(
                idempotency, org.mockito.Mockito.mock(AuditRepository.class), mapper),
            new TutorInteractionService.ConversationStore(conversations, messages),
            new ar.edu.utn.frc.tup.piv.llm.application.service.TutorMetrics(),
            2000);

    var response =
        service.respond(
            new TutorInteractionService.Request(
                new TutorInteractionService.Request.Identity(
                    UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
                new TutorInteractionService.Request.Content("¿Cómo pruebo un borde?", null),
                new TutorInteractionService.Request.Safety("low", null)),
            UUID.randomUUID(),
            new CallerIdentity("practice-service", UUID.randomUUID(), "req", null));

    assertThat(response.state()).isEqualTo("completed");
    assertThat(onlyRecordFor("us232-consumer-tutor").outcome()).isEqualTo(Outcome.OK);
  }

  @Test
  void ragGenerationConsumerUsesOpenAiCompatibleProviderForTheGenerationStep() {
    assignTutorToOpenAiCompatible("us232-consumer-rag", "{\"apiKey\":\"sk-local-us232\"}");
    UUID cohort = UUID.randomUUID();
    UUID documentId = UUID.randomUUID();
    var documents = org.mockito.Mockito.mock(RagDocumentRepository.class);
    var document =
        new RagDocument(
            new RagDocument.Identity(documentId, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("material.pdf", 100, 1, 1, "preview"),
            new RagDocument.Lifecycle(true));
    org.mockito.Mockito.when(documents.findActiveByCourse(cohort)).thenReturn(List.of(document));
    org.mockito.Mockito.when(documents.findById(documentId)).thenReturn(Optional.of(document));
    var embeddings = org.mockito.Mockito.mock(EmbeddingInvocationService.class);
    org.mockito.Mockito.when(embeddings.embed(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any()))
        .thenReturn(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
    var vectorStore = org.mockito.Mockito.mock(VectorStorePort.class);
    org.mockito.Mockito.when(vectorStore.searchTopK(org.mockito.ArgumentMatchers.eq(cohort),
        org.mockito.ArgumentMatchers.eq(List.of(documentId)), org.mockito.ArgumentMatchers.any(),
        org.mockito.ArgumentMatchers.anyInt()))
        .thenReturn(
            List.of(
                DocumentChunk.of(
                    new DocumentChunk.Identity(UUID.randomUUID(), UUID.randomUUID(), documentId),
                    new DocumentChunk.Location("material.pdf", 1, 0),
                    new DocumentChunk.Content(
                        "Material sintético sobre pruebas de borde.", 0.95))));
    var conversations = org.mockito.Mockito.mock(ConversationRepository.class);
    org.mockito.Mockito.when(conversations.save(org.mockito.ArgumentMatchers.any()))
        .thenAnswer(invocation -> invocation.getArgument(0));
    var messages = org.mockito.Mockito.mock(MessageRepository.class);
    org.mockito.Mockito.when(messages.findByConversationId(org.mockito.ArgumentMatchers.any())).thenReturn(List.of());
    var idempotency = org.mockito.Mockito.mock(IdempotencyRepository.class);
    org.mockito.Mockito.when(idempotency.replay(org.mockito.ArgumentMatchers.anyString(),
        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString()))
        .thenReturn(Optional.empty());
    var service =
        new RagChatService(
            models,
            new RagChatService.RagRetrieval(
            embeddings, vectorStore, documents,
            () -> new ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy(-1, 8, 1)),
            new TutorInteractionService.ConversationStore(conversations, messages),
            new RagQueryGuardrail(),
            new RagChatService.Bookkeeping(
                org.mockito.Mockito.mock(AuditRepository.class), idempotency, mapper),
            new RagChatService.Timeouts(2000, 2000));

    var response = service.responder(new RagChatService.Request(cohort, UUID.randomUUID(), List.of(documentId),
        "¿Qué dice el material?", null), UUID.randomUUID(),
        new CallerIdentity("practice-service", UUID.randomUUID(), "req", null));

    assertThat(response.estado()).isEqualTo("OK");
    assertThat(onlyRecordFor("us232-consumer-rag").outcome()).isEqualTo(Outcome.OK);
  }

  @Test
  void calibrationEvaluationRunnerConsumerUsesEvaluatorSchemaThroughModelInvocationService() throws Exception {
    assignFunctionToOpenAiCompatible("evaluator", "us232-consumer-evaluator", "{\"apiKey\":\"sk-local-us232\"}");
    UUID runId = UUID.randomUUID();
    UUID rubricVersion = UUID.randomUUID();
    UUID goldenSet = UUID.randomUUID();
    var runs = org.mockito.Mockito.mock(CalibrationRunProgressPort.class);
    org.mockito.Mockito.when(runs.findById(runId)).thenReturn(Optional.of(new CalibrationRun(runId, "RUNNING",
        0, rubricVersion, goldenSet, UUID.randomUUID(), null, null, "MANUAL", null, null)));
    var rubrics = org.mockito.Mockito.mock(EffectiveRubricConfigurationPort.class);
    org.mockito.Mockito.when(rubrics.weightsAndPrompts(rubricVersion)).thenReturn(
        java.util.Arrays.stream(ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension.values())
            .map(dimension -> new ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionInput(
                dimension, dimension.name().toLowerCase(java.util.Locale.ROOT), "criterio",
                new ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors(
                    new ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor("bajo", 25, "bajo"),
                    new ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor("medio", 60, "medio"),
                    new ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor("alto", 90, "alto")),
                java.math.BigDecimal.valueOf(20)))
            .toList());
    var goldenSets = org.mockito.Mockito.mock(GoldenSetCasesPort.class);
    org.mockito.Mockito.when(goldenSets.casesOf(goldenSet)).thenReturn(List.of(
        new ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseDetail(UUID.randomUUID(),
            mapper.readTree("[{\"role\":\"alumno\",\"content\":\"caso sintético\"}]"),
            mapper.readTree("{\"challenge\":\"synthetic\"}"),
            mapper.readTree("{\"autonomy\":80,\"clarity\":80,\"progression\":80,\"compliance\":80,\"efficiency\":80}"))));
    var workflow = org.mockito.Mockito.mock(CalibrationWorkflowService.class);
    // Sin PAR-14 publicado por Backoffice la corrida falla: el runner no inventa umbrales.
    var limits = new Par14Thresholds(null, null, organizationScope);
    limits.update(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID,
        mapper.createObjectNode().put("average", 3.5).put("dimension", 8), 1L);
    var runner =
        new CalibrationEvaluationRunner(
            new CalibrationEvaluationRunner.Repositories(
                runs,
                org.mockito.Mockito.mock(CalibrationCaseResultPort.class),
                rubrics,
                goldenSets),
            models,
            workflow,
            mapper,
            2000,
            limits);

    runner.run(runId);

    org.mockito.Mockito.verify(workflow).finish(org.mockito.ArgumentMatchers.eq(runId),
        org.mockito.ArgumentMatchers.eq(true));
    assertThat(onlyRecordFor("us232-consumer-evaluator").outcome()).isEqualTo(Outcome.OK);
  }

  private void chat(HttpExchange exchange) throws IOException {
    calls.incrementAndGet();
    String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    var requestJson = mapper.readTree(request);
    String prompt = requestJson.path("messages").path(0).path("content").asText();
    if (request.contains("us232-slow")) {
      sleep(250);
    }
    String content = request.contains("us232-invalid")
        ? ""
        : request.contains("us232-consumer-evaluator")
            ? evaluatorEnvelope(prompt)
            : "Pensá primero en el caso mínimo y después en el borde que rompe tu solución.";
    byte[] body = ("""
        {"choices":[{"message":{"content":%s}}],"usage":{"prompt_tokens":3,"completion_tokens":4}}
        """).formatted(json.writeValueAsString(content)).getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(200, body.length);
    exchange.getResponseBody().write(body);
    exchange.close();
  }

  private String evaluatorEnvelope(String prompt) {
    Matcher matcher = PROFILE_HASH_PATTERN.matcher(prompt);
    if (!matcher.find()) {
      throw new IllegalArgumentException("El prompt EVALUATOR debe incluir el profileHash WP10-B");
    }
    var envelope = mapper.createObjectNode();
    envelope.put("schemaVersion", "1.0");
    envelope.put("profileHash", matcher.group(1));
    var scores = envelope.putArray("scores");
    for (String dimension : List.of("autonomy", "clarity", "progression", "compliance", "efficiency")) {
      scores.addObject().put("unitId", dimension).put("score", 80);
    }
    return envelope.toString();
  }

  private void assignTutorToOpenAiCompatible(String modelId, String secrets) {
    assignFunctionToOpenAiCompatible("tutor", modelId, secrets);
  }

  private void assignFunctionToOpenAiCompatible(String function, String modelId, String secrets) {
    var credential =
        credentials.create(
            new ProviderCredentialRepository.NewCredential(
                "openai-compatible",
                "local-" + modelId,
                Map.of("baseUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1"),
                crypto.encrypt(secrets),
                "sk-local"),
            TEACHER);
    var model = new ModelDescriptor(modelId, modelId, "test", CAPABILITIES, Map.of("runtime", "local-openai-compatible"));
    var deployment = credentials.createCandidate(credential.id(), model, 1);
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled, updated_at) "
            + "values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, ?, true, now()) on conflict (organization_id, function) do update set "
            + "model_deployment_id=excluded.model_deployment_id, enabled=true, updated_at=now()",
        function, deployment.id());
  }

  private CallRecord onlyRecordFor(String modelId) {
    List<CallRecord> records = recordsFor(modelId);
    assertThat(records).hasSize(1);
    return records.get(0);
  }

  private List<CallRecord> recordsFor(String modelId) {
    return usageLog.recent(500).stream()
        .filter(record -> modelId.equals(record.model()))
        .toList();
  }

  private void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }
}
