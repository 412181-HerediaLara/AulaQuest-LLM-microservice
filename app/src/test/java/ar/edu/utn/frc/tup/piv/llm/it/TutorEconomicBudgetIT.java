package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostQuotes;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import static ar.edu.utn.frc.tup.piv.llm.it.TutorRagIT.practiceAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** HTTP LLM + M1 + transporte HTTP local + PostgreSQL reales; no es una E2E de plataforma desplegada. */
@Import(TutorEconomicBudgetIT.IsolatedDatabase.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TutorEconomicBudgetIT extends AbstractIntegrationIT {
  private static final UUID COURSE = UUID.fromString("20000000-0000-4000-8000-000000000001");
  private static final UUID DEPLOYMENT = UUID.fromString("20000000-0000-4000-8000-000000000002");
  private static final UUID CREDENTIAL = UUID.fromString("20000000-0000-4000-8000-000000000003");
  private static final UUID PRICE = UUID.fromString("20000000-0000-4000-8000-000000000004");
  private static final UUID EMBEDDING = UUID.fromString("20000000-0000-4000-8000-000000000005");
  private static final UUID EMBEDDING_PRICE = UUID.fromString("20000000-0000-4000-8000-000000000006");
  private static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  private static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
  @MockitoBean private CourseMembershipPort memberships;
  @Autowired private RagDocumentRepository documents;
  @Autowired private AgentMentionService agent;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatService agentChat;
  @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
  private ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort assignments;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService ragChat;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort vectors;

  static {
    DATABASE.start();
    PROVIDER.start();
  }

  @DynamicPropertySource
  static void economicProperties(DynamicPropertyRegistry registry) {
    String prefix = "llm.gateway.economy.";
    registry.add(prefix + "multidomain.flows", () -> "RAG_CHAT,AGENT_MENTION,AGENT_CHAT");
    registry.add(prefix + "observation-enabled", () -> true);
    registry.add(prefix + "charging-enabled", () -> true);
    registry.add(prefix + "balance-protection-enabled", () -> true);
    registry.add(prefix + "recovery-enabled", () -> true);
    registry.add(prefix + "recovery-delay-ms", () -> 3600000);
    registry.add(prefix + "enabled-functions", () -> "TUTOR");
    registry.add(prefix + "individual.mode", () -> "ENFORCE");
    registry.add(prefix + "individual.initial-allocation-usd", () -> "1.0000");
    registry.add(prefix + "individual.activation.cutoff", () -> "2026-01-01T00:00:00Z");
    registry.add(prefix + "individual.activation.reference", () -> "synthetic-prospective-cutover");
    registry.add(prefix + "individual.activation.cohorts[0]", COURSE::toString);
    registry.add(prefix + "individual.prices[0].deployment-id", DEPLOYMENT::toString);
    registry.add(prefix + "individual.prices[0].credential-id", CREDENTIAL::toString);
    registry.add(prefix + "individual.prices[0].configuration-sha256",
        () -> ProviderCostQuotes.configurationFingerprint(configuration()));
    registry.add(prefix + "individual.prices[0].price-source", () -> "ai_model_price:" + PRICE);
    registry.add(prefix + "individual.prices[0].limits.max-input-tokens", () -> 20000);
    registry.add(prefix + "individual.prices[0].limits.max-output-tokens", () -> 2048);
    registry.add(prefix + "individual.prices[0].limits.token-bound", () -> "BYTE_BPE");
    registry.add(prefix + "individual.prices[1].deployment-id", EMBEDDING::toString);
    registry.add(prefix + "individual.prices[1].credential-id", CREDENTIAL::toString);
    registry.add(prefix + "individual.prices[1].configuration-sha256",
        () -> ProviderCostQuotes.configurationFingerprint(configuration()));
    registry.add(prefix + "individual.prices[1].price-source", () -> "ai_model_price:" + EMBEDDING_PRICE);
    registry.add(prefix + "individual.prices[1].limits.max-input-tokens", () -> 20000);
    registry.add(prefix + "individual.prices[1].limits.max-output-tokens", () -> 0);
    registry.add(prefix + "individual.prices[1].limits.token-bound", () -> "BYTE_BPE");
    registry.add("llm.tutor.retrieval.enabled", () -> true);
    registry.add("llm.tutor.retrieval.timeout-ms", () -> 10000);
    registry.add("llm.tutor.intent-classifier.enabled", () -> true);
    // El arranque frío de HTTP/JDBC no debe consumir el plazo funcional del caso feliz.
    registry.add("llm.tutor.invocation-timeout-ms", () -> 20000);
    registry.add("llm.tutor.intent-classifier.timeout-ms", () -> 10000);
  }

  @AfterAll
  static void stopProvider() {
    PROVIDER.stop();
  }

  @AfterEach
  void conversationalByDefault() {
    // El contexto se comparte entre ITs: el modo conversacional vuelve a su valor por defecto.
    agent.setConversational(true);
  }

  @BeforeEach
  void economicFixture() throws Exception {
    // Las cuentas de este IT miden la mención que se abstiene sin modelo, que es el
    // comportamiento con el modo conversacional apagado.
    agent.setConversational(false);
    PROVIDER.resetAll();
    jdbc.update("delete from llm.personal_key_course_activation where course_cohort_id = ?", COURSE);
    when(modes.modeOf(any())).thenReturn(CourseAiMode.AI_ENABLED);
    when(memberships.membership(any(), any(), any())).thenAnswer(call ->
        new CourseMembershipPort.Membership(TEACHER.equals(call.getArgument(1)) ? "TEACHER" : "STUDENT", "ACTIVE", true, true));
    var encrypted = crypto.encrypt("{\"apiKey\":\"synthetic-test-only\"}");
    jdbc.update("""
        insert into llm.provider_credentials(organization_id, id,provider_key,display_name,public_configuration,
          encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)
        values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'openai-compatible','synthetic-' || gen_random_uuid(), ?::jsonb, ?, ?, 'synthetic', ?, 'ACTIVE')
        on conflict (id) do nothing
        """, CREDENTIAL, json.writeValueAsString(configuration()), encrypted.value(), encrypted.nonce(), TEACHER);
    jdbc.update("""
        insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,model_version,capabilities,evaluator_state)
        values (?, ?, 'openai-compatible', '1', 'gpt-4o-mini', '1', '{}'::jsonb, 'CANDIDATE') on conflict (id) do nothing
        """, DEPLOYMENT, CREDENTIAL);
    for (String function : new String[] {"tutor", "moderator", "agent"}) {
      jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
          + " values (?,?,?) on conflict (course_cohort_id,function) do update set model_deployment_id = excluded.model_deployment_id",
          COURSE, function, DEPLOYMENT);
    }
    jdbc.update("insert into llm.ai_model_price(id,provider,model,usd_per_1k_input,usd_per_1k_output,effective_from)"
        + " values (?,'openai-compatible','gpt-4o-mini',0.001,0.002,'2026-01-01') on conflict (id) do nothing", PRICE);
    jdbc.update("""
        insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,model_version,capabilities,evaluator_state)
        values (?, ?, 'openai-compatible', '1', 'synthetic-embedding', '1', '{}'::jsonb, 'CANDIDATE') on conflict (id) do nothing
        """, EMBEDDING, CREDENTIAL);
    jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
        + " values (?,'embedding',?) on conflict (course_cohort_id,function) do update set model_deployment_id = excluded.model_deployment_id",
        COURSE, EMBEDDING);
    jdbc.update("insert into llm.ai_model_price(id,provider,model,usd_per_1k_input,usd_per_1k_output,effective_from)"
        + " values (?,'openai-compatible','synthetic-embedding',0.001,0,'2026-01-01') on conflict (id) do nothing", EMBEDDING_PRICE);
    // El curso es propio de la organización de test: el saldo y el RAG se leen dentro de ella.
    ownCourse(COURSE);
    byte[] fixture = "synthetic fixture".getBytes(StandardCharsets.UTF_8);
    documents.save(new RagDocument(new RagDocument.Identity(UUID.randomUUID(), COURSE, OffsetDateTime.now()),
        new RagDocument.Metadata("synthetic.pdf", fixture.length, 1, 0, "synthetic"), new RagDocument.Lifecycle(true)), fixture);
    jdbc.update("insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by)"
        + " values (?,1,10,?) on conflict (course_cohort_id,version) do nothing", COURSE, TEACHER);
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo("/v1/chat/completions")).atPriority(1)
        .withRequestBody(WireMock.containing("asks_solution")).willReturn(WireMock.okJson(reply("{\"intent\":\"legitimate\"}"))));
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo("/v1/chat/completions")).atPriority(10)
        .willReturn(WireMock.okJson(reply("Una variable representa un valor. ¿Qué valor necesitás recordar en este paso?"))));
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.okJson(
        json.writeValueAsString(Map.of("data", List.of(Map.of("index", 0, "embedding", Collections.nCopies(768, 0.01))),
            "usage", Map.of("prompt_tokens", 100, "total_tokens", 100))))));
  }

  @Test
  void ragAndAgentBothSettleRetrievalAndGenerationWithoutSharingAStudentOrReplayIdentity() throws Exception {
    UUID document = documents.findActiveByCourse(COURSE).getFirst().id();
    var chunks = java.util.stream.IntStream.range(0, 4).mapToObj(index ->
        ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk.nuevo(COURSE, document, "synthetic.pdf", 1, index,
            "Una variable representa un valor que puede cambiar durante la ejecución de un programa.")).toList();
    float[] vector = new float[768];
    java.util.Arrays.fill(vector, 0.01f);
    var embedded = new ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult(vector, "openai-compatible", "synthetic-embedding");
    vectors.indexChunks(document, chunks, Collections.nCopies(chunks.size(), embedded));
    try {
      UUID ragStudent = UUID.randomUUID();
      var actor = new ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity("practice-service", ragStudent,
          UUID.randomUUID().toString(), "00-12345678901234567890123456789012-1234567890123456-01");
      var request = new ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService.Request(
          COURSE, ragStudent, List.of(document), "¿Qué significa una variable?", null);
      UUID key = UUID.randomUUID();
      var response = ragChat.responder(request, key, actor);
      assertThat(response.estado()).isEqualTo("OK");
      assertThat(attemptCount(ragStudent)).isEqualTo(2);
      assertThat(settled(ragStudent)).isEqualByComparingTo("0.00030000");
      assertThat(ragChat.responder(request, key, actor)).isEqualTo(response);
      assertThat(attemptCount(ragStudent)).isEqualTo(2);

      UUID agentStudent = UUID.randomUUID();
      String message = UUID.randomUUID().toString();
      String body = json.writeValueAsString(Map.of("message_id", message, "cohort_id", COURSE,
          "thread_id", "synthetic-" + message, "sender_role", "student", "student_id", agentStudent,
          "text", "¿Qué significa una variable?"));
      var first = mvc.perform(agentAs(agentStudent, post("/api/llm/v1/agent/mentions")).content(body)).andReturn().getResponse();
      assertThat(first.getStatus()).as(first.getContentAsString()).isEqualTo(200);
      assertThat(attemptCount(agentStudent)).isEqualTo(2);
      assertThat(settled(agentStudent)).isEqualByComparingTo("0.00030000");
      var replay = mvc.perform(agentAs(agentStudent, post("/api/llm/v1/agent/mentions")).content(body)).andReturn().getResponse();
      assertThat(replay.getContentAsString()).isEqualTo(first.getContentAsString());
      assertThat(attemptCount(agentStudent)).isEqualTo(2);
      assertThat(settled(ragStudent)).isEqualByComparingTo("0.00030000");
      PROVIDER.verify(2, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/embeddings")));
      PROVIDER.verify(2, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/chat/completions")));
    } finally {
      vectors.deleteChunks(document);
    }
  }

  @Test
  void ragHttpChargesEmbeddingToTheStudentAndReplaysWithoutAnotherPhysicalAttempt() throws Exception {
    UUID student = UUID.randomUUID();
    UUID document = documents.findActiveByCourse(COURSE).getFirst().id();
    String body = ragInput(student, document);
    UUID key = UUID.randomUUID();
    var first = mvc.perform(ragAs(student, post("/api/llm/rag/chat"))
        .header("Idempotency-Key", key).content(body)).andReturn().getResponse();
    assertThat(first.getStatus()).as(first.getContentAsString()).isEqualTo(200);
    assertThat(attemptCount(student)).isEqualTo(1);
    assertThat(settled(student)).isEqualByComparingTo("0.00010000");
    var replay = mvc.perform(ragAs(student, post("/api/llm/rag/chat"))
        .header("Idempotency-Key", key).content(body)).andReturn().getResponse();
    assertThat(replay.getStatus()).as(replay.getContentAsString()).isEqualTo(200);
    assertThat(json.readTree(replay.getContentAsString())).isEqualTo(json.readTree(first.getContentAsString()));
    assertThat(attemptCount(student)).isEqualTo(1);
    PROVIDER.verify(1, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/embeddings")));
    PROVIDER.verify(0, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/chat/completions")));
  }

  @Test
  void ragHttpRejectsForeignInactiveAndUnfundedStudentsBeforeDispatch() throws Exception {
    UUID student = UUID.randomUUID();
    UUID document = documents.findActiveByCourse(COURSE).getFirst().id();
    String body = ragInput(student, document);
    var mismatch = mvc.perform(ragAs(UUID.randomUUID(), post("/api/llm/rag/chat"))
        .header("Idempotency-Key", UUID.randomUUID()).content(body)).andReturn().getResponse();
    assertThat(mismatch.getStatus()).isEqualTo(403);
    when(memberships.membership(any(), org.mockito.ArgumentMatchers.eq(student), any()))
        .thenReturn(new CourseMembershipPort.Membership("STUDENT", "INACTIVE", false, false));
    var inactive = mvc.perform(ragAs(student, post("/api/llm/rag/chat"))
        .header("Idempotency-Key", UUID.randomUUID()).content(body)).andReturn().getResponse();
    assertThat(inactive.getStatus()).isEqualTo(403);
    when(memberships.membership(any(), org.mockito.ArgumentMatchers.eq(student), any()))
        .thenReturn(new CourseMembershipPort.Membership("STUDENT", "ACTIVE", true, false));
    jdbc.update("insert into llm.student_ai_allocation(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by,reason)"
        + " values (?,?,0,'PROFESSOR_ASSIGNMENT',?,?,'synthetic exhaustion')", COURSE, student, UUID.randomUUID(), TEACHER);
    var unfunded = mvc.perform(ragAs(student, post("/api/llm/rag/chat"))
        .header("Idempotency-Key", UUID.randomUUID()).content(body)).andReturn().getResponse();
    assertThat(unfunded.getStatus()).as(unfunded.getContentAsString()).isEqualTo(429);
    assertThat(json.readTree(unfunded.getContentAsString()).path("error").asText()).isEqualTo("ai_balance_exhausted");
    assertThat(attemptCount(student)).isZero();
    assertThat(PROVIDER.getAllServeEvents()).isEmpty();
  }

  private String ragInput(UUID student, UUID document) throws Exception {
    return json.writeValueAsString(Map.of("course_cohort_id", COURSE, "learner_id", student,
        "document_ids", List.of(document), "pregunta", "¿Qué significa una variable?"));
  }

  @Test
  void ragTeacherRemainsInstitutionalAndCoursesFailureDoesNotExposeAnyStudentData() throws Exception {
    UUID student = UUID.randomUUID();
    String body = ragInput(student, documents.findActiveByCourse(COURSE).getFirst().id());
    var teacher = mvc.perform(ragAs(TEACHER, post("/api/llm/rag/chat"))
        .header("Idempotency-Key", UUID.randomUUID()).content(body)).andReturn().getResponse();
    assertThat(teacher.getStatus()).as(teacher.getContentAsString()).isEqualTo(200);
    assertThat(attemptCount(student)).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.gateway_economic_accounts where student_id = ?",
        Long.class, student)).isZero();
    when(memberships.membership(any(), org.mockito.ArgumentMatchers.eq(student), any()))
        .thenThrow(ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode.SERVICE_UNAVAILABLE.exception("Courses no disponible"));
    PROVIDER.resetRequests();
    var unavailable = mvc.perform(ragAs(student, post("/api/llm/rag/chat"))
        .header("Idempotency-Key", UUID.randomUUID()).content(body)).andReturn().getResponse();
    assertThat(unavailable.getStatus()).as(unavailable.getContentAsString()).isEqualTo(503);
    assertThat(PROVIDER.getAllServeEvents()).isEmpty();
  }

  private static MockHttpServletRequestBuilder ragAs(UUID student, MockHttpServletRequestBuilder request) {
    return economicAs(student, request).header("X-Service-Scopes", "llm.rag.query");
  }

  @Test
  void agentAuthenticatesBeforeReplayAndInsufficientBalanceStopsBeforeEmbedding() throws Exception {
    UUID student = UUID.randomUUID();
    String message = UUID.randomUUID().toString();
    String body = json.writeValueAsString(Map.of("message_id", message, "cohort_id", COURSE,
        "thread_id", "synthetic-" + message, "sender_role", "student", "student_id", student, "text", "¿Qué significa una variable?"));
    String spoofedRole = body.replace("\"sender_role\":\"student\"", "\"sender_role\":\"teacher\"");
    var spoofed = mvc.perform(agentAs(student, post("/api/llm/v1/agent/mentions")).content(spoofedRole))
        .andReturn().getResponse();
    assertThat(spoofed.getStatus()).as(spoofed.getContentAsString()).isEqualTo(403);
    assertThat(attemptCount(student)).isZero();
    var first = mvc.perform(agentAs(student, post("/api/llm/v1/agent/mentions")).content(body)).andReturn().getResponse();
    assertThat(first.getStatus()).as(first.getContentAsString()).isEqualTo(200);
    assertThat(attemptCount(student)).isEqualTo(1);
    assertThat(settled(student)).isEqualByComparingTo("0.00010000");
    var replay = mvc.perform(agentAs(student, post("/api/llm/v1/agent/mentions")).content(body)).andReturn().getResponse();
    assertThat(replay.getStatus()).as(replay.getContentAsString()).isEqualTo(200);
    assertThat(replay.getContentAsString()).isEqualTo(first.getContentAsString());
    assertThat(attemptCount(student)).isEqualTo(1);
    var mismatch = mvc.perform(agentAs(UUID.randomUUID(), post("/api/llm/v1/agent/mentions")).content(body)).andReturn().getResponse();
    assertThat(mismatch.getStatus()).isEqualTo(403);
    var reduced = mvc.perform(asTeacher(put("/api/llm/courses/" + COURSE + "/ai-budget/students/" + student), COURSE)
        .header("Idempotency-Key", UUID.randomUUID())
        .content("{\"allocated_usd\":\"0.0001\",\"reason\":\"synthetic exhaustion\"}")).andReturn().getResponse();
    assertThat(reduced.getStatus()).as(reduced.getContentAsString()).isEqualTo(200);
    String next = body.replace(message, UUID.randomUUID().toString());
    var denied = mvc.perform(agentAs(student, post("/api/llm/v1/agent/mentions")).content(next)).andReturn().getResponse();
    assertThat(denied.getStatus()).as(denied.getContentAsString()).isEqualTo(429);
    assertThat(json.readTree(denied.getContentAsString()).path("error").asText()).isEqualTo("ai_balance_exhausted");
    assertThat(attemptCount(student)).isEqualTo(1);
    PROVIDER.verify(1, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/embeddings")));
  }

  private static MockHttpServletRequestBuilder agentAs(UUID student, MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "service").header("X-Service-Id", "chat-service")
        .header("X-Service-Scopes", "llm.agent.mention").header("X-Delegated-User", student)
        .header("X-User-Roles", "STUDENT").header("X-Request-Id", UUID.randomUUID())
        .header("traceparent", "00-12345678901234567890123456789012-1234567890123456-01")
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON);
  }

  @Test
  void aRealCourseTeacherRemainsOutsideIndividualChargingWithoutTheGlobalLegacyIdentityFlag() throws Exception {
    String message = UUID.randomUUID().toString();
    String body = json.writeValueAsString(Map.of("message_id", message, "cohort_id", COURSE,
        "thread_id", "synthetic-" + message, "sender_role", "teacher", "student_id", TEACHER, "text", "¿Qué significa una variable?"));
    long attemptsBefore = jdbc.queryForObject("select count(*) from llm.ai_call_log where course_cohort_id = ?", Long.class, COURSE);
    var reply = mvc.perform(agentAs(TEACHER, post("/api/llm/v1/agent/mentions"))
        .header("X-User-Roles", "TEACHER").content(body)).andReturn().getResponse();
    assertThat(reply.getStatus()).as(reply.getContentAsString()).isEqualTo(200);
    // El recorrido docente legacy conserva atribución de curso, no inventa pagador alumno.
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where course_cohort_id = ?", Long.class, COURSE))
        .isEqualTo(attemptsBefore + 1);
    assertThat(jdbc.queryForObject("select count(*) from llm.gateway_economic_accounts"
        + " where course_cohort_id = ? and student_id = ?", Long.class, COURSE, TEACHER)).isZero();
    PROVIDER.verify(1, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/embeddings")));
  }

  @Test
  void completeTutorChargesClassifierRetrievalAndAnswerReplaysBlocksAndResumesAfterTopUp() throws Exception {
    UUID student = UUID.randomUUID();
    String key = UUID.randomUUID().toString();
    String input = input(student);
    var first = mvc.perform(economicAs(student, post("/api/llm/tutor/interactions"))
        .header("Idempotency-Key", key).content(input)).andReturn().getResponse();
    assertThat(first.getStatus()).as(first.getContentAsString()).isEqualTo(200);
    assertThat(json.readTree(first.getContentAsString()).path("state").asText()).isEqualTo("completed");
    assertThat(attemptCount(student)).isEqualTo(3);
    assertThat(settled(student)).as("Evidencia física: %s", jdbc.queryForList(
        "select function_key, attempt_state, usage_quality, input_tokens, output_tokens from llm.ai_call_log where user_id = ?", student))
        .isEqualByComparingTo("0.00050000");
    var replay = mvc.perform(economicAs(student, post("/api/llm/tutor/interactions"))
        .header("Idempotency-Key", key).content(input)).andReturn().getResponse();
    assertThat(json.readTree(replay.getContentAsString())).isEqualTo(json.readTree(first.getContentAsString()));
    assertThat(attemptCount(student)).isEqualTo(3);
    String studentPath = "/api/llm/courses/" + COURSE + "/ai-budget/students/" + student;
    var reduced = mvc.perform(asTeacher(put(studentPath), COURSE).header("Idempotency-Key", UUID.randomUUID())
        .content("{\"allocated_usd\":\"0.0005\",\"reason\":\"synthetic exhaustion\"}")).andReturn().getResponse();
    assertThat(reduced.getStatus()).as(reduced.getContentAsString()).isEqualTo(200);
    String rejectedKey = UUID.randomUUID().toString();
    String rejectedInput = input(student);
    for (int repeat = 0; repeat < 2; repeat++) {
      var rejected = mvc.perform(economicAs(student, post("/api/llm/tutor/interactions"))
          .header("Idempotency-Key", rejectedKey).content(rejectedInput)).andReturn().getResponse();
      assertThat(rejected.getStatus()).as(rejected.getContentAsString()).isEqualTo(429);
      assertThat(json.readTree(rejected.getContentAsString()).path("error").asText()).isEqualTo("ai_balance_exhausted");
    }
    assertThat(attemptCount(student)).isEqualTo(3);
    var topped = mvc.perform(asHumanAdmin(post(studentPath + "/top-ups")).header("Idempotency-Key", UUID.randomUUID())
        .content("{\"amount_usd\":\"1\",\"reason\":\"synthetic extension\"}")).andReturn().getResponse();
    assertThat(topped.getStatus()).as(topped.getContentAsString()).isEqualTo(200);
    var next = mvc.perform(economicAs(student, post("/api/llm/tutor/interactions"))
        .header("Idempotency-Key", UUID.randomUUID()).content(input(student))).andReturn().getResponse();
    assertThat(next.getStatus()).as(next.getContentAsString()).isEqualTo(200);
    assertThat(attemptCount(student)).isEqualTo(6);
    var balance = mvc.perform(economicAs(student, get("/api/llm/me/ai-economic-balance"))
        .param("course_cohort_id", COURSE.toString())).andReturn().getResponse();
    assertThat(json.readTree(balance.getContentAsString()).path("available_usd").asText()).isEqualTo("0.99950000");
    PROVIDER.verify(4, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/chat/completions")));
    PROVIDER.verify(2, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/embeddings")));
  }

  /** Laboratory tariff and identities exist only in this ephemeral test database. */
  @Test
  void administrativeCreditsThenReservedTutorConsumptionSettleAndReplayWithoutAnotherGrant() throws Exception {
    UUID student = UUID.randomUUID();
    String budget = "/api/llm/courses/" + COURSE + "/ai-budget";
    var total = mvc.perform(asHumanAdmin(put("/api/llm/admin/courses/" + COURSE + "/ai-budget"))
        .content("{\"total_usd\":\"12\",\"reason\":\"isolated laboratory capacity\"}"))
        .andReturn().getResponse();
    assertThat(total.getStatus()).as(total.getContentAsString()).isEqualTo(200);
    String allocation = budget + "/students/" + student + "/credit-allocation";
    var assigned = mvc.perform(asHumanTeacher(put(allocation), COURSE)
        .header("Idempotency-Key", UUID.randomUUID())
        .content("{\"credits\":\"100000\",\"reason\":\"isolated laboratory assignment\"}"))
        .andReturn().getResponse();
    assertThat(assigned.getStatus()).as(assigned.getContentAsString()).isEqualTo(200);
    UUID rechargeKey = UUID.randomUUID();
    String recharge = budget + "/students/" + student + "/top-ups/credits";
    String rechargeBody = "{\"credits\":\"1000\",\"reason\":\"isolated laboratory recharge\"}";
    for (int replay = 0; replay < 2; replay++) {
      var topped = mvc.perform(asHumanTeacher(post(recharge), COURSE).header("Idempotency-Key", rechargeKey)
          .content(rechargeBody)).andReturn().getResponse();
      assertThat(topped.getStatus()).as(topped.getContentAsString()).isEqualTo(200);
    }
    var before = creditSummary(student);
    assertThat(before.path("balance").path("allocated").path("exact_credits").asText()).isEqualTo("101000.000");
    assertThat(before.path("availability").path("initialization_status").asText()).isEqualTo("UNINITIALIZED");
    assertThat(jdbc.queryForObject("select count(*) from llm.gateway_economic_accounts where student_id=?",
        Long.class, student)).isZero();
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo("/v1/chat/completions")).atPriority(0)
        .withRequestBody(WireMock.containing("asks_solution"))
        .willReturn(WireMock.okJson(reply("{\"intent\":\"legitimate\"}")).withFixedDelay(2000)));
    String body = input(student);
    UUID key = UUID.randomUUID();
    var request = economicAs(student, post("/api/llm/tutor/interactions"))
        .header("Idempotency-Key", key).content(body);
    try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
      var running = executor.submit(() -> mvc.perform(request).andReturn().getResponse());
      BigDecimal reserved = awaitReservation(student, running);
      assertThat(reserved).isPositive();
      var during = creditSummary(student);
      assertThat(new BigDecimal(during.path("balance").path("reserved").path("exact_credits").asText())).isPositive();
      var first = running.get(30, java.util.concurrent.TimeUnit.SECONDS);
      assertThat(first.getStatus()).as(first.getContentAsString()).isEqualTo(200);
      assertThat(json.readTree(first.getContentAsString()).path("state").asText()).isEqualTo("completed");
      var replay = mvc.perform(economicAs(student, post("/api/llm/tutor/interactions"))
          .header("Idempotency-Key", key).content(body)).andReturn().getResponse();
      assertThat(json.readTree(replay.getContentAsString())).isEqualTo(json.readTree(first.getContentAsString()));
    }
    assertThat(settled(student)).isEqualByComparingTo("0.00050000");
    assertThat(attemptCount(student)).isEqualTo(3);
    var after = creditSummary(student);
    assertThat(after.path("balance").path("allocated").path("exact_credits").asText()).isEqualTo("101000.000");
    assertThat(after.path("balance").path("consumed").path("exact_credits").asText()).isEqualTo("50.000");
    assertThat(after.path("balance").path("reserved").path("exact_credits").asText()).isEqualTo("0.000");
    assertThat(after.path("balance").path("available").path("exact_credits").asText()).isEqualTo("100950.000");
    assertThat(jdbc.queryForObject("select count(*) from llm.gateway_economic_initializations i"
        + " join llm.gateway_economic_accounts a on a.id=i.account_id where a.student_id=?", Long.class, student)).isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.student_ai_allocation where student_id=?"
        + " and source='AUTO_INITIAL'", Long.class, student)).isZero();
    var movements = mvc.perform(economicAs(student, get("/api/llm/me/ai-consumption/history"))
        .param("course_cohort_id", COURSE.toString()).param("view", "MOVEMENTS")).andReturn().getResponse();
    assertThat(movements.getStatus()).as(movements.getContentAsString()).isEqualTo(200);
    assertThat(movements.getContentAsString()).contains("ALLOCATION", "TOP_UP", "CONSUMPTION");
    assertThat(PROVIDER.getAllServeEvents()).hasSize(3);
    assertThat(PROVIDER.getAllServeEvents()).allSatisfy(event ->
        assertThat(event.getRequest().getUrl()).isIn("/v1/chat/completions", "/v1/embeddings"));
  }

  private com.fasterxml.jackson.databind.JsonNode creditSummary(UUID student) throws Exception {
    var response = mvc.perform(economicAs(student, get("/api/llm/me/ai-consumption"))
        .param("course_cohort_id", COURSE.toString())).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
    return json.readTree(response.getContentAsString());
  }

  private BigDecimal awaitReservation(UUID student, java.util.concurrent.Future<?> running) throws InterruptedException {
    long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
    BigDecimal reserved = BigDecimal.ZERO;
    while (!running.isDone() && System.nanoTime() < deadline) {
      reserved = jdbc.queryForObject("select coalesce(sum(u.reserved_usd),0) from llm.gateway_economic_account_usage u"
          + " join llm.gateway_economic_accounts a on a.id=u.account_id where a.student_id=?", BigDecimal.class, student);
      if (reserved.signum() > 0) {
        return reserved;
      }
      Thread.sleep(20);
    }
    return reserved;
  }

  /** Missing, stale or future prices fail before any financial initialization. */
  @ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(ints = {0, 1, 2})
  void invalidTutorPriceDoesNotOpenAnAccountOrGrantBeforeRejecting(int invalidPrice) throws Exception {
    invalidateTutorPrice(invalidPrice);
    UUID student = UUID.randomUUID();
    try {
      var response = mvc.perform(economicAs(student, post("/api/llm/tutor/interactions"))
          .header("Idempotency-Key", UUID.randomUUID()).content(input(student))).andReturn().getResponse();
      assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(503);
      assertThat(json.readTree(response.getContentAsString()).path("error").asText()).isEqualTo("ai_pricing_unavailable");
      for (String table : List.of("gateway_economic_accounts", "student_ai_allocation")) {
        assertThat(jdbc.queryForObject("select count(*) from llm." + table + " where student_id=?", Long.class, student)).isZero();
      }
      assertThat(PROVIDER.getAllServeEvents()).isEmpty();
    } finally {
      jdbc.update("delete from llm.ai_model_price where provider='openai-compatible' and model='gpt-4o-mini'");
    }
  }


  /** Multidomain admission must reject before auto-initializing a real SQL account. */
  @ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(ints = {0, 1, 2})
  void invalidMultidomainPriceDoesNotOpenAnAccountOrGrantBeforeRejecting(int invalidPrice) throws Exception {
    invalidateTutorPrice(invalidPrice);
    UUID student = UUID.randomUUID();
    UUID document = documents.findActiveByCourse(COURSE).getFirst().id();
    try {
      var response = mvc.perform(ragAs(student, post("/api/llm/rag/chat"))
          .header("Idempotency-Key", UUID.randomUUID()).content(ragInput(student, document))).andReturn().getResponse();
      assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(503);
      assertThat(json.readTree(response.getContentAsString()).path("error").asText()).isEqualTo("ai_pricing_unavailable");
      for (String table : List.of("gateway_economic_accounts", "student_ai_allocation")) {
        assertThat(jdbc.queryForObject("select count(*) from llm." + table + " where student_id=?", Long.class, student)).isZero();
      }
      assertThat(attemptCount(student)).isZero();
      assertThat(PROVIDER.getAllServeEvents()).isEmpty();
    } finally {
      jdbc.update("delete from llm.ai_model_price where provider='openai-compatible' and model='gpt-4o-mini'");
    }
  }

  private void invalidateTutorPrice(int invalidPrice) {
    if (invalidPrice == 2) {
      jdbc.update("update llm.ai_model_price set effective_from='3000-01-01T00:00:00Z' where id=?", PRICE);
    } else if (invalidPrice == 1) {
      jdbc.update("update llm.ai_model_price set id=? where id=?", UUID.randomUUID(), PRICE);
    } else {
      jdbc.update("delete from llm.ai_model_price where id=?", PRICE);
    }
  }

  @ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
  void personalTutorWithUnknownPriceDoesNotRequireTheSystemAnswerPriceOrDebitItsCost(boolean personalFails) throws Exception {
    UUID personal = activatePersonalTutor();
    if (personalFails) {
      PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo("/v1/chat/completions")).atPriority(0)
          .withRequestBody(WireMock.containing("personal-synthetic")).willReturn(WireMock.aResponse().withStatus(403)
              .withBody("{\"error\":{\"code\":\"access_denied\"}}")));
    }
    UUID unpriced = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,model_version,capabilities,evaluator_state)"
        + " values (?,?,'openai-compatible','1','unpriced-system','1','{}'::jsonb,'CANDIDATE')", unpriced, CREDENTIAL);
    jdbc.update("update llm.course_function_model_config set model_deployment_id = ? where course_cohort_id = ? and function = 'tutor'",
        unpriced, COURSE);
    UUID student = UUID.randomUUID();
    String input = input(student);
    UUID key = UUID.randomUUID();
    var first = mvc.perform(economicAs(student, post("/api/llm/tutor/interactions"))
        .header("Idempotency-Key", key).content(input)).andReturn().getResponse();
    assertThat(first.getStatus()).as(first.getContentAsString()).isEqualTo(personalFails ? 503 : 200);
    if (personalFails) {
      assertThat(json.readTree(first.getContentAsString()).path("code").asText()).isEqualTo("LLM_AI_PRICING_UNAVAILABLE");
    } else {
      assertThat(json.readTree(first.getContentAsString()).path("state").asText()).isEqualTo("completed");
    }
    assertThat(settled(student)).isEqualByComparingTo("0.00030000");
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where user_id = ? and credential_id = ?"
        + " and credential_scope = 'USER' and cost_usd is null and economic_operation_id is null", Long.class, student, personal))
        .isEqualTo(1);
    var replay = mvc.perform(economicAs(student, post("/api/llm/tutor/interactions"))
        .header("Idempotency-Key", key).content(input)).andReturn().getResponse();
    assertThat(replay.getStatus()).isEqualTo(first.getStatus());
    if (!personalFails) {
      assertThat(json.readTree(replay.getContentAsString())).isEqualTo(json.readTree(first.getContentAsString()));
    } else {
      assertThat(json.readTree(replay.getContentAsString()).path("code").asText()).isEqualTo("LLM_AI_PRICING_UNAVAILABLE");
    }
    assertThat(attemptCount(student)).isEqualTo(3);
    PROVIDER.verify(0, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/chat/completions"))
        .withRequestBody(WireMock.containing("unpriced-system")));
  }

  @ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
  void personalFailureOnlyAuthorizesTheSystemFallbackIfTheCanonicalAccountCanAffordIt(boolean affordable) throws Exception {
    activatePersonalTutor();
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo("/v1/chat/completions")).atPriority(0)
        .withRequestBody(WireMock.containing("personal-synthetic")).willReturn(WireMock.aResponse().withStatus(403)
            .withBody("{\"error\":{\"code\":\"access_denied\"}}")));
    UUID student = UUID.randomUUID();
    var reduceDuringPersonalCall = new java.util.concurrent.atomic.AtomicBoolean(!affordable);
    if (!affordable) {
      // Carrera real de capacidad: una asignación nueva absorbe solo el consumo ya
      // liquidado mientras el proveedor personal responde. No hay lock JDBC durante HTTP.
      PROVIDER.addMockServiceRequestListener((request, response) -> {
        if (request.getBodyAsString().contains("personal-synthetic") && reduceDuringPersonalCall.compareAndSet(true, false)) {
          jdbc.update("insert into llm.student_ai_allocation(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by,reason)"
              + " values (?,?,0.0003,'PROFESSOR_ASSIGNMENT',?,?,'synthetic concurrent reduction')",
              COURSE, student, UUID.randomUUID(), TEACHER);
        }
      });
    }
    try {
      var response = mvc.perform(economicAs(student, post("/api/llm/tutor/interactions"))
          .header("Idempotency-Key", UUID.randomUUID()).content(input(student))).andReturn().getResponse();
      assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(affordable ? 200 : 429);
      assertThat(settled(student)).isEqualByComparingTo(affordable ? "0.00050000" : "0.00030000");
      PROVIDER.verify(affordable ? 2 : 1, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/chat/completions"))
          .withRequestBody(WireMock.containing("gpt-4o-mini")));
    } finally {
      reduceDuringPersonalCall.set(false);
    }
  }

  private UUID activatePersonalTutor() throws Exception {
    UUID credential = UUID.randomUUID();
    UUID deployment = UUID.randomUUID();
    var encrypted = crypto.encrypt("{\"apiKey\":\"synthetic-personal-only\"}");
    jdbc.update("""
        insert into llm.provider_credentials(organization_id,id,provider_key,display_name,public_configuration,
          encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,owner_user_id)
        values ('a0000000-0000-4000-8000-000000000001'::uuid,?,'openai-compatible','synthetic personal',?::jsonb,?,?,'synthetic',?,'ACTIVE','USER',?)
        """, credential, json.writeValueAsString(configuration()), encrypted.value(), encrypted.nonce(), TEACHER, TEACHER);
    jdbc.update("insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,model_version,capabilities,evaluator_state)"
        + " values (?,?,'openai-compatible','1','personal-synthetic','1','{}'::jsonb,'CANDIDATE')", deployment, credential);
    jdbc.update("insert into llm.personal_key_course_activation(owner_user_id,course_cohort_id,function,model_deployment_id)"
        + " values (?,?,'tutor',?)", TEACHER, COURSE, deployment);
    return credential;
  }

  @Test
  void agentChatUsesTheActiveTeacherKey() throws Exception {
    UUID personal = activatePersonalTutor();
    jdbc.update("update llm.personal_key_course_activation set function = 'agent'"
        + " where course_cohort_id = ? and owner_user_id = ? and function = 'tutor'", COURSE, TEACHER);
    UUID student = UUID.randomUUID();
    allocateAgentChat(student);
    var actor = ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity.ofUser(student, "req-agent-personal",
        "00-12345678901234567890123456789012-1234567890123456-01");

    var turn = agentChat.ask(COURSE, actor, "Hola", null, UUID.randomUUID());

    assertThat(turn.reply().content()).isNotBlank();
    PROVIDER.verify(1, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/chat/completions"))
        .withRequestBody(WireMock.containing("personal-synthetic")));
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where user_id=? and credential_id=?"
        + " and credential_scope='USER' and function_key='AGENT'", Long.class, student, personal)).isEqualTo(1);
  }

  @Test
  void agentChatQuotesItsOwnModelWhenTutorHasNoModel() {
    var tutor = ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR;
    var agentFunction = ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.AGENT;
    org.mockito.Mockito.doReturn(java.util.Optional.empty()).when(assignments).findConfiguration(tutor, COURSE);
    org.mockito.Mockito.doReturn(java.util.Optional.empty()).when(assignments).findConfiguration(tutor);
    UUID student = UUID.randomUUID();
    allocateAgentChat(student);
    var actor = ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity.ofUser(student, "req-agent-quote",
        "00-12345678901234567890123456789012-1234567890123456-01");

    var turn = agentChat.ask(COURSE, actor, "Hola", null, UUID.randomUUID());

    assertThat(turn.reply().content()).isNotBlank();
    org.mockito.Mockito.verify(assignments, org.mockito.Mockito.atLeastOnce()).findConfiguration(agentFunction, COURSE);
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where user_id=? and deployment_id=?"
        + " and function_key='AGENT'", Long.class, student, DEPLOYMENT)).isEqualTo(1);
    assertThat(settled(student)).isPositive();
  }

  private void allocateAgentChat(UUID student) {
    jdbc.update("insert into llm.student_ai_allocation(course_cohort_id,student_id,allocated_usd,source,"
        + "idempotency_key,created_by,reason) values (?,?,0.05,'PROFESSOR_ASSIGNMENT',?,?,'agent chat test')",
        COURSE, student, UUID.randomUUID(), TEACHER);
  }

  @Test
  void personalTimeoutKeepsPhysicalEvidenceAndOnlySettlesSystemAuxiliariesAcrossReplay() throws Exception {
    UUID personal = activatePersonalTutor();
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo("/v1/chat/completions")).atPriority(0)
        .withRequestBody(WireMock.containing("personal-synthetic"))
        .willReturn(WireMock.aResponse().withStatus(408).withBody("{\"error\":{\"code\":\"timeout\"}}")));
    UUID student = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    String body = input(student);
    var first = mvc.perform(economicAs(student, post("/api/llm/tutor/interactions"))
        .header("Idempotency-Key", key).content(body)).andReturn().getResponse();
    assertThat(first.getStatus()).as(first.getContentAsString()).isEqualTo(200);
    assertThat(json.readTree(first.getContentAsString()).path("state").asText()).isEqualTo("unavailable");
    var replay = mvc.perform(economicAs(student, post("/api/llm/tutor/interactions"))
        .header("Idempotency-Key", key).content(body)).andReturn().getResponse();
    assertThat(json.readTree(replay.getContentAsString())).isEqualTo(json.readTree(first.getContentAsString()));
    assertThat(attemptCount(student)).isEqualTo(3);
    assertThat(settled(student)).isEqualByComparingTo("0.00030000");
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where user_id=? and credential_id=?"
        + " and credential_scope='USER' and economic_operation_id is null and request_id is not null"
        + " and traceparent is not null", Long.class, student, personal)).isEqualTo(1);
    PROVIDER.verify(1, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/chat/completions"))
        .withRequestBody(WireMock.containing("gpt-4o-mini")));
  }

  @Test
  void enforceKeepsTheLocalEmbeddingFactButOnlySettlesExternalClassifierAndAnswer() throws Exception {
    UUID credential = UUID.randomUUID();
    UUID deployment = UUID.randomUUID();
    var encrypted = crypto.encrypt("{}");
    jdbc.update("insert into llm.provider_credentials(organization_id, id,provider_key,display_name,public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
        + " values ('a0000000-0000-4000-8000-000000000001'::uuid, ?,'onnx-local','synthetic local','{}'::jsonb,?,?,'none',?,'ACTIVE')", credential,
        encrypted.value(), encrypted.nonce(), TEACHER);
    jdbc.update("insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,model_version,capabilities,evaluator_state)"
        + " values (?,?,'onnx-local','1','synthetic-local','1','{}'::jsonb,'CANDIDATE')", deployment, credential);
    jdbc.update("update llm.course_function_model_config set model_deployment_id = ? where course_cohort_id = ? and function = 'embedding'",
        deployment, COURSE);
    UUID student = UUID.randomUUID();
    var response = mvc.perform(economicAs(student, post("/api/llm/tutor/interactions"))
        .header("Idempotency-Key", UUID.randomUUID()).content(input(student))).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
    assertThat(json.readTree(response.getContentAsString()).path("state").asText()).isEqualTo("completed");
    assertThat(attemptCount(student)).isEqualTo(3);
    assertThat(settled(student)).isEqualByComparingTo("0.00040000");
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where user_id = ? and deployment_id = ?"
        + " and price_source is null and economic_operation_id is null", Long.class, student, deployment)).isEqualTo(1);
    PROVIDER.verify(0, WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/embeddings")));
  }

  @ParameterizedTest
  @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
  void courseWithoutAiShortCircuitsBeforeCreditReservationOrDispatchEvenWithEnforcement(CourseAiMode mode) throws Exception {
    UUID student = UUID.randomUUID();
    String body = input(student);
    UUID key = UUID.randomUUID();
    when(modes.modeOf(COURSE)).thenReturn(mode);
    var first = mvc.perform(economicAs(student, post("/api/llm/tutor/interactions"))
        .header("Idempotency-Key", key).content(body)).andReturn().getResponse();
    assertThat(first.getStatus()).as(first.getContentAsString()).isEqualTo(200);
    var response = json.readTree(first.getContentAsString());
    assertThat(response.path("state").asText()).isEqualTo("unavailable");
    assertThat(response.path("incident_reason").asText()).isEqualTo("ai_disabled");
    var replay = mvc.perform(economicAs(student, post("/api/llm/tutor/interactions"))
        .header("Idempotency-Key", key).content(body)).andReturn().getResponse();
    assertThat(replay.getStatus()).as(replay.getContentAsString()).isEqualTo(200);
    assertThat(json.readTree(replay.getContentAsString())).isEqualTo(response);
    assertThat(attemptCount(student)).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.student_ai_allocation"
        + " where course_cohort_id = ? and student_id = ?", Long.class, COURSE, student)).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.gateway_economic_accounts"
        + " where course_cohort_id = ? and student_id = ?", Long.class, COURSE, student)).isZero();
    assertThat(PROVIDER.getAllServeEvents()).isEmpty();
  }

  private static MockHttpServletRequestBuilder economicAs(UUID student, MockHttpServletRequestBuilder request) {
    return practiceAs(student, request).header("X-Request-Id", UUID.randomUUID().toString())
        .header("traceparent", "00-12345678901234567890123456789012-1234567890123456-01");
  }

  private long attemptCount(UUID student) {
    return jdbc.queryForObject("select count(*) from llm.ai_call_log where course_cohort_id = ? and user_id = ?",
        Long.class, COURSE, student);
  }

  private BigDecimal settled(UUID student) {
    return jdbc.queryForObject("select sum(e.delta_usd) from llm.gateway_economic_entries e"
        + " join llm.gateway_economic_accounts a on a.id = e.account_id where a.course_cohort_id = ? and a.student_id = ?",
        BigDecimal.class, COURSE, student);
  }

  private static Map<String, String> configuration() {
    return Map.of("baseUrl", PROVIDER.baseUrl());
  }

  private String reply(String content) throws Exception {
    return json.writeValueAsString(Map.of("choices", java.util.List.of(Map.of("message", Map.of("content", content))),
        "usage", Map.of("prompt_tokens", 100, "completion_tokens", 50)));
  }

  private static String input(UUID student) {
    return "{\"attempt_id\":\"" + UUID.randomUUID() + "\",\"challenge_id\":\"" + UUID.randomUUID()
        + "\",\"course_cohort_id\":\"" + COURSE + "\",\"learner_id\":\"" + student
        + "\",\"message\":\"¿Qué significa una variable?\",\"risk_level\":\"low\"}";
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class IsolatedDatabase {
    @Bean
    SyntheticLocalEmbeddingProvider syntheticLocalEmbeddingProvider() {
      return new SyntheticLocalEmbeddingProvider();
    }

    @Bean
    @Primary
    DataSource budgetDataSource() {
      return new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
    }
  }
}
