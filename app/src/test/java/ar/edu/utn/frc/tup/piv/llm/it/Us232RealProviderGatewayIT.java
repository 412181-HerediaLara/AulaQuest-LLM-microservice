package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationRunWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.MessageRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallRecord;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.Outcome;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;

class Us232RealProviderGatewayIT extends AbstractIntegrationIT {
  /** Hash de perfil WP10-B que el evaluador debe devolver tal como lo recibió en el prompt. */
  private static final Pattern PROFILE_HASH_PATTERN = Pattern.compile("profileHash.*?([a-f0-9]{64})");
  /** Puntajes de referencia de {@code GoldenSetFlowIT.CASE}: con ellos la corrida aprueba. */
  private static final Map<String, Integer> REFERENCE_SCORES =
      Map.of("autonomy", 85, "clarity", 90, "progression", 88, "compliance", 92, "efficiency", 85);
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(true, true, true, true, true, true, false, true, false);
  private static final ProviderCapabilities CALIBRATION_CAPABILITIES =
      new ProviderCapabilities(true, true, true, true, true, true, false, false, false);

  @Autowired ModelInvocationService models;
  @Autowired ProviderCredentialRepository credentials;
  @Autowired GatewayUsageLog usageLog;
  @Autowired ObjectMapper mapper;
  @Autowired CalibrationRunWorker worker;
  @Autowired CalibrationRunRepository calibrationRuns;
  /** Permiso de calibración de Cursos: en tests Cursos no está levantado, así que se resuelve como ALLOWED. */
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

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

  /**
   * Una calibración de punta a punta: encolada por la API, reclamada por {@link CalibrationRunWorker}
   * y ejecutada por {@code RealCalibrationExecutor}. Cada llamada del evaluador tiene que salir por el
   * AI Gateway hacia el proveedor OpenAI-compatible local, y la corrida tiene que aprobar.
   */
  @Test
  void calibrationRunThroughRealExecutorReachesOpenAiCompatibleProviderThroughGateway() throws Exception {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
    releaseEvaluatorLeftovers();
    seedEvaluatorBudgetPolicy();
    drainCalibrationQueue();
    activateEvaluatorOnOpenAiCompatible("us232-consumer-evaluator", "{\"apiKey\":\"sk-local-us232\"}");
    Setup setup = publishedGoldenSetAndRubric();
    String runId = enqueue(setup);

    dispatchStabilityGroup();

    var run = run(setup, runId);
    assertThat(run.path("state").asText()).as("corrida: %s", run).isEqualTo("PASSED");
    // Las llamadas del evaluador llegaron al servidor OpenAI-compatible local, es decir, salieron por el gateway.
    assertThat(calls.get()).isPositive();
  }

  /** Golden set y rúbrica publicados del curso, igual que en {@code CalibrationFlowIT}. */
  private record Setup(UUID course, String goldenSetId, String rubricId) { }

  private Setup publishedGoldenSetAndRubric() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    String golden = "/api/llm/courses/" + course + "/golden-sets";
    String goldenSetId =
        body(mvc.perform(asHumanTeacher(post(golden), course).content("{\"name\":\"US232\"}"))
                .andExpect(status().isCreated()))
            .path("id")
            .asText();
    for (int i = 0; i < 3; i++) {
      mvc.perform(asHumanTeacher(post(golden + "/" + goldenSetId + "/cases"), course)
              .content(GoldenSetFlowIT.CASE))
          .andExpect(status().isCreated());
    }
    mvc.perform(asHumanTeacher(post(golden + "/" + goldenSetId + "/publish"), course))
        .andExpect(status().isOk());
    String rubricId =
        body(mvc.perform(
                    asHumanTeacher(post("/api/llm/courses/" + course + "/rubrics"), course)
                        .content(
                            "{\"template_version_id\":\"10000000-0000-0000-0000-000000000002\",\"name\":\"US232\"}"))
                .andExpect(status().isCreated()))
            .path("id")
            .asText();
    mvc.perform(asHumanTeacher(post("/api/llm/courses/" + course + "/rubrics/" + rubricId + "/publish"), course))
        .andExpect(status().isNoContent());
    return new Setup(course, goldenSetId, rubricId);
  }

  private String enqueue(Setup setup) throws Exception {
    String payload = "{\"rubric_version_id\":\"" + setup.rubricId()
        + "\",\"golden_set_version_id\":\"" + setup.goldenSetId() + "\"}";
    return body(mvc.perform(
                asHumanTeacher(post("/api/llm/courses/" + setup.course() + "/calibrations"), setup.course())
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .content(payload))
            .andExpect(status().isAccepted()))
        .path("id")
        .asText();
  }

  private com.fasterxml.jackson.databind.JsonNode run(Setup setup, String runId) throws Exception {
    return body(mvc.perform(
                asHumanTeacher(get("/api/llm/courses/" + setup.course() + "/calibrations/" + runId), setup.course()))
            .andExpect(status().isOk()));
  }

  /** Cada enqueue crea un grupo de estabilidad de tres corridas (PAR-14): hay que procesarlas todas. */
  private void dispatchStabilityGroup() {
    for (int i = 0; i < 3; i++) {
      worker.dispatch();
    }
  }

  /** La cola de corridas es global: se vacía lo que dejaron otros ITs para reclamar solo las propias. */
  private void drainCalibrationQueue() {
    while (true) {
      var claimed = calibrationRuns.claimNextQueued();
      if (claimed.isEmpty()) {
        return;
      }
      calibrationRuns.fail(claimed.orElseThrow().id(), "TEST_DRAINED", "Fila residual de otro IT");
    }
  }

  private void seedEvaluatorBudgetPolicy() {
    jdbc.update("delete from llm.gateway_budget_policies where function_key = 'EVALUATOR'");
    jdbc.update(
        "insert into llm.gateway_budget_policies "
            + "(organization_id, policy_id, function_key, period_kind, max_calls, max_tokens, max_cost_usd, reason) "
            + "values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'EVALUATOR', 'UTC_DAY', 100000, 100000000, 100000.0, 'US232 IT')",
        UUID.randomUUID());
  }

  /** El evaluador y el objetivo de calibración son únicos: libera los que dejaron otros ITs. */
  private void releaseEvaluatorLeftovers() {
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE', calibration_target=false"
        + " where evaluator_state='ACTIVE' or calibration_target");
  }

  /** Registra el despliegue del evaluador apuntando al servidor local, como hace el flujo de calibración. */
  private void activateEvaluatorOnOpenAiCompatible(String modelId, String secrets) {
    var credential =
        credentials.create(
            new ProviderCredentialRepository.NewCredential(
                "openai-compatible",
                "local-" + modelId,
                Map.of("baseUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1"),
                crypto.encrypt(secrets),
                "sk-local"),
            TEACHER);
    // Sin provider_fingerprint: el ejecutor de calibración no puede verificarlo contra el servidor local.
    var model = new ModelDescriptor(modelId, modelId, "test", CALIBRATION_CAPABILITIES, Map.of("runtime", "local-openai-compatible"));
    var deployment = credentials.createCandidate(credential.id(), model, 3);
    credentials.markChatVerified(deployment.id());
    credentials.activate(deployment.id());
  }

  private void chat(HttpExchange exchange) throws IOException {
    calls.incrementAndGet();
    String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    if (request.contains("us232-slow")) {
      sleep(250);
    }
    String content = request.contains("us232-invalid")
        ? ""
        : request.contains("us232-consumer-evaluator")
            ? evaluatorEnvelope(request)
            : "Pensá primero en el caso mínimo y después en el borde que rompe tu solución.";
    byte[] body = ("""
        {"choices":[{"message":{"content":%s}}],"usage":{"prompt_tokens":3,"completion_tokens":4}}
        """).formatted(json.writeValueAsString(content)).getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(200, body.length);
    exchange.getResponseBody().write(body);
    exchange.close();
  }

  private String evaluatorEnvelope(String request) {
    // Sin hash en el prompt se devuelve un valor fijo, como en CalibrationFlowIT: el ejecutor decide.
    Matcher matcher = PROFILE_HASH_PATTERN.matcher(request);
    String profileHash = matcher.find() ? matcher.group(1) : "invalid-profile-hash";
    var envelope = mapper.createObjectNode();
    envelope.put("schemaVersion", "1.0");
    envelope.put("profileHash", profileHash);
    var scores = envelope.putArray("scores");
    REFERENCE_SCORES.forEach((dimension, score) -> scores.addObject().put("unitId", dimension).put("score", score));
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
