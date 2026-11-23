package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderId;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** La cadena principal, respaldo y plataforma de punta a punta contra Postgres y un proveedor
 * simulado: qué key elige cada turno, qué dice el error del turno sobre el siguiente y que lo dicho
 * coincide con lo que el turno siguiente usa; las keys que se saltean y por qué; el modelo del
 * docente para cada función; y que una compuerta que rechaza no toca ninguna key. */
@org.springframework.context.annotation.Import(StudentKeyAssistantIT.FixedStudentEndpointServedByWireMock.class)
@org.springframework.test.context.TestPropertySource(properties = {"llm.student-keys.admitted-providers=",
    "llm.student-keys.allow-insecure-http=true"})
class StudentKeyChainIT extends AbstractIntegrationIT {
  private static final String STEPS = "/api/llm/assistant/steps";
  private static final String PRIMARY_SECRET = "sk-primary-RAWSECRET-0123456789abcdef";
  private static final String BACKUP_SECRET = "sk-backup-RAWSECRET-fedcba9876543210";
  private static final String SYSTEM_SECRET = "sk-system-RAWSECRET-0011223344556677";
  private static final String PRIMARY_MASK = "sk-p...cdef";
  private static final String BACKUP_MASK = "sk-b...3210";
  private static final String CHAT = "/v1/chat/completions";
  private static final String THEN = "STUDENT_THEN_SYSTEM";
  private static final String ONLY = "STUDENT_ONLY";
  private static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());

  @Autowired GatewayBudget budget;
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID attempt = UUID.randomUUID();
  private final UUID systemCredential = UUID.randomUUID();
  private final UUID openaiDeploymentCredential = UUID.randomUUID();
  private final UUID primaryCredential = UUID.randomUUID();
  private final UUID backupCredential = UUID.randomUUID();
  private final UUID systemDeployment = UUID.randomUUID();
  private final UUID openaiCode = UUID.randomUUID();
  private final UUID geminiCode = UUID.randomUUID();
  private final UUID openaiTutor = UUID.randomUUID();
  private final UUID classifierDeployment = UUID.randomUUID();

  @BeforeAll
  static void startProvider() {
    PROVIDER.start();
    StudentKeyAssistantIT.servedBy = PROVIDER.baseUrl();
  }

  @AfterAll
  static void stopProvider() {
    PROVIDER.stop();
  }

  @BeforeEach
  void fixture() throws Exception {
    // El gateway arranca su presupuesto con el consumo del día que dejaron las clases anteriores en
    // el mismo JVM: sin esto, el paso del sistema puede responder 503 por un tope ajeno al test.
    budget.restore(List.of());
    PROVIDER.resetAll();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
        + " on conflict (course_id) do nothing", course, TestOrganization.ID);
    var system = crypto.encrypt("{\"apiKey\":\"" + SYSTEM_SECRET + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
        + " values (?,?,'openai-compatible',?,?::jsonb,?,?,'sk-s...6677',?,'ACTIVE')", TestOrganization.ID,
        systemCredential, "Sistema " + systemCredential, providerConfiguration(), system.value(), system.nonce(),
        TEACHER);
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
        + " values (?,?,'openai-compatible',?,?::jsonb,?,?,'sk-s...6677',?,'ACTIVE')", TestOrganization.ID,
        openaiDeploymentCredential, "OpenAI " + openaiDeploymentCredential, fixedStudentConfiguration(),
        system.value(), system.nonce(), TEACHER);
    deployment(systemDeployment, "sys-model");
    // Los modelos BYOK salen del catálogo; solo el del sistema usa una credencial de la organización.
    ByokCatalogSeed.catalogModel(jdbc, openaiCode, TEACHER, TestOrganization.ID, null, "openai-compatible",
        fixedStudentConfiguration(), "openai-model");
    ByokCatalogSeed.catalogModel(jdbc, geminiCode, TEACHER, TestOrganization.ID, null, "openai-compatible",
        providerConfiguration(), "gemini-model");
    ByokCatalogSeed.catalogModel(jdbc, openaiTutor, TEACHER, TestOrganization.ID, null, "openai-compatible",
        fixedStudentConfiguration(), "openai-tutor-model");
    for (String function : List.of("tutor", "code_agent")) {
      jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
          + " values (?,?,?)", course, function, systemDeployment);
    }
    studentKey(primaryCredential, "openai", 1, PRIMARY_SECRET, PRIMARY_MASK);
    studentKey(backupCredential, backupProvider(), 2, BACKUP_SECRET, BACKUP_MASK);
    policy(THEN);
    pin("openai", "code_agent", openaiCode, "openai-model");
    pin(backupProvider(), "code_agent", geminiCode, "gemini-model");
    enable(openaiCode, false, true);
    enable(geminiCode, false, true);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    chat(SYSTEM_SECRET, 200, "Pensá en recorrer la lista.");
    chat(PRIMARY_SECRET, 200, "Probá con un acumulador.");
    chat(BACKUP_SECRET, 200, "Probá con un bucle.");
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.assistant_turn_credential where student_id = ?", student);
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
    purgeCallLog("user_id = ?", student);
    jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", course);
    jdbc.update("delete from llm.function_availability_policy where organization_id = ?", TestOrganization.ID);
    jdbc.update("delete from llm.byok_enabled_model where deployment_id in (?, ?, ?)", openaiCode, geminiCode,
        openaiTutor);
    jdbc.update("delete from llm.model_deployments where id in (?, ?, ?, ?, ?)", systemDeployment, openaiCode,
        geminiCode, openaiTutor, classifierDeployment);
    ByokCatalogSeed.dropEmptyProviders(jdbc);
    jdbc.update("delete from llm.provider_credentials where id in (?, ?, ?, ?)", systemCredential,
        openaiDeploymentCredential, primaryCredential, backupCredential);
    jdbc.update("delete from llm.course_organizations where course_id = ?", course);
  }

  // Fixtures

  // El adaptador de prueba redirige la dirección fija de OpenAI al proveedor simulado.
  private String fixedStudentConfiguration() throws Exception {
    return json.writeValueAsString(Map.of("baseUrl", ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog.OPENAI_BASE_URL));
  }

  private String providerConfiguration() throws Exception {
    return json.writeValueAsString(Map.of("baseUrl", PROVIDER.baseUrl() + "/v1"));
  }

  private String backupProvider() {
    return ByokProviderId.of("openai-compatible", PROVIDER.baseUrl() + "/v1");
  }

  private void deployment(UUID id, String model) {
    deployment(id, model, systemCredential);
  }

  private void deployment(UUID id, String model, UUID credential) {
    jdbc.update("insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,"
        + "model_version,capabilities,evaluator_state) values (?,?,'openai-compatible','1',?,'1','{}'::jsonb,"
        + "'CANDIDATE')", id, credential, model);
  }

  private void studentKey(UUID credential, String provider, int priority, String secret, String mask)
      throws Exception {
    var encrypted = crypto.encrypt("{\"apiKey\":\"" + secret + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,"
        + "owner_user_id) values (?,?,'openai-compatible',?,?::jsonb,?,?,?,?,'ACTIVE','STUDENT',?)",
        TestOrganization.ID, credential, "Asistente " + provider,
        "openai".equals(provider) ? fixedStudentConfiguration() : providerConfiguration(), encrypted.value(),
        encrypted.nonce(), mask, student, student);
    jdbc.update("insert into llm.student_assistant_key(id,organization_id,student_id,provider,credential_id,"
        + "status,consent_version,consent_accepted_at,created_at,priority)"
        + " values (?,?,?,?,?,'ACTIVE','byok-v1',now(),now(),?)", UUID.randomUUID(), TestOrganization.ID, student,
        provider, credential, priority);
  }

  // El nivel socrático no responde sin su clasificador: el curso recibe un modelo moderador que
  // devuelve una lectura legítima.
  private void healthyClassifier() throws Exception {
    deployment(classifierDeployment, "mod-model");
    jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
        + " values (?,'moderator',?)", course, classifierDeployment);
    String reply = json.writeValueAsString(Map.of("choices", List.of(Map.of("message", Map.of("role", "assistant",
        "content", "{\"intent\":\"legitimate\",\"confidence\":0.99}"), "finish_reason", "stop")),
        "usage", Map.of("prompt_tokens", 10, "completion_tokens", 5)));
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT)).atPriority(2)
        .withHeader("Authorization", WireMock.equalTo("Bearer " + SYSTEM_SECRET))
        .withRequestBody(WireMock.matching(".*mod-model.*"))
        .willReturn(WireMock.aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody(reply)));
  }

  private void policy(String mode) {
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,?,'SYSTEM_ONLY',?,now())",
        TestOrganization.ID, course, mode, TEACHER);
  }

  private void pin(String provider, String function, UUID deployment, String model) {
    jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,function,"
        + "model_id,deployment_id,position) values (?,?,?,?,?,?,0)", TestOrganization.ID, course, provider,
        function, model, deployment);
  }

  private void unpin(String provider, String function) {
    jdbc.update("delete from llm.course_student_key_model where course_cohort_id = ? and provider = ?"
        + " and function = ?", course, provider, function);
  }

  private void enable(UUID deployment, boolean tutor, boolean codeAgent) {
    // El ADMIN acepta el modelo para ASISTIDO y AGENTE, incluso con retención desconocida.
    jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,code_agent_enabled,"
        + "updated_by,updated_at,accepted_for_assisted_levels,accepted_by,accepted_at)"
        + " values (?,?,?,?,?,now(),true,?,now())", TestOrganization.ID, deployment, tutor, codeAgent,
        TEACHER, TEACHER);
  }

  private void chat(String secret, int status, String content) throws Exception {
    String body = status == 200 ? json.writeValueAsString(Map.of("choices",
        List.of(Map.of("message", Map.of("role", "assistant", "content", content), "finish_reason", "stop")),
        "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20)))
        : "{\"error\":{\"message\":\"Incorrect API key provided: " + secret + "\"}}";
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT)).atPriority(status == 200 ? 5 : 1)
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret))
        .willReturn(WireMock.aResponse().withStatus(status).withHeader("Content-Type", "application/json")
            .withBody(body)));
    if (status == 200) {
      PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT)).atPriority(4)
          .withHeader("Authorization", WireMock.equalTo("Bearer " + secret))
          .withRequestBody(WireMock.containing("\"stream\":true"))
          .willReturn(WireMock.aResponse().withHeader("Content-Type", "text/event-stream")
              .withBody(sse(content))));
    }
  }

  private String sse(String content) throws Exception {
    String delta = json.writeValueAsString(Map.of("choices",
        List.of(Map.of("index", 0, "delta", Map.of("content", content)))));
    String end = json.writeValueAsString(Map.of("choices",
        List.of(Map.of("index", 0, "delta", Map.of(), "finish_reason", "stop")),
        "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20)));
    String separator = String.valueOf((char) 10).repeat(2);
    return "data: " + delta + separator + "data: " + end + separator + "data: [DONE]" + separator;
  }

  // The provider rejects the key of the student (a rejection wins over the good answer).
  private void fails(String secret, int status) throws Exception {
    chat(secret, status, "");
  }

  private void recovers(String secret) throws Exception {
    PROVIDER.removeStub(PROVIDER.getStubMappings().stream()
        .filter(stub -> stub.getPriority() != null && stub.getPriority() == 1).findFirst().orElseThrow());
    chat(secret, 200, "Probá otra vez.");
  }

  // Requests

  private String body(String assistance, String turnId, String keyMode) throws Exception {
    Map<String, Object> context = new LinkedHashMap<>();
    context.put("attempt_id", attempt);
    context.put("student_id", student);
    context.put("course_id", course);
    context.put("attempt_mode", "PRACTICE");
    context.put("language", "java");
    context.put("turn_id", turnId);
    context.put("student_key_mode", keyMode);
    return json.writeValueAsString(Map.of("assistance", assistance,
        "messages", List.of(Map.of("role", "user", "content", "¿Cómo sumo una lista?")),
        "tools", List.of(), "attempt_context", context));
  }

  private MockHttpServletRequestBuilder call(String body) {
    return post(STEPS).header("X-Principal-Type", "service").header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.assistant.step").header("Idempotency-Key", UUID.randomUUID().toString())
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }

  private JsonNode step(String body, int status) throws Exception {
    MockHttpServletResponse response = mvc.perform(call(body)).andReturn().getResponse();
    String text = response.getContentAsString();
    assertThat(response.getStatus()).as(text).isEqualTo(status);
    assertThat(text).doesNotContain(PRIMARY_SECRET).doesNotContain(BACKUP_SECRET).doesNotContain(SYSTEM_SECRET)
        .doesNotContain(PRIMARY_MASK).doesNotContain(BACKUP_MASK).doesNotContain("fallback_next_turn");
    return json.readTree(text);
  }

  private JsonNode ask(String turn, String mode, int status) throws Exception {
    return step(body("ASSISTED", turn, mode), status);
  }

  private String stream(String body) throws Exception {
    MvcResult started = mvc.perform(call(body).accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(request().asyncStarted()).andReturn();
    started.getAsyncResult(10000);
    String events = mvc.perform(asyncDispatch(started)).andReturn().getResponse().getContentAsString();
    assertThat(events).doesNotContain(PRIMARY_SECRET).doesNotContain(BACKUP_SECRET).doesNotContain(PRIMARY_MASK)
        .doesNotContain(BACKUP_MASK);
    return events;
  }

  // Provider side and database

  private List<LoggedRequest> calls(String secret) {
    return PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret)));
  }

  private String modelSentWith(String secret) throws Exception {
    return json.readTree(calls(secret).getLast().getBodyAsString()).get("model").asText();
  }

  private List<String> routingReasons() {
    return jdbc.queryForList("select routing_reason from llm.ai_call_log where user_id = ? order by occurred_at",
        String.class, student);
  }

  private Map<String, Object> turnRow(String turn) {
    return jdbc.queryForMap("select credential_scope, key_role, next_turn_source, skipped_keys::text skipped_keys,"
        + " credential_id from llm.assistant_turn_credential where student_id = ? and turn_id = ?", student, turn);
  }

  private Map<String, Object> keyRow(String provider) {
    return jdbc.queryForMap("select status, last_failure_reason, consecutive_failures from llm.student_assistant_key"
        + " where student_id = ? and provider = ?", student, provider);
  }

  // Tests: the chain of the turn (AC-69, AC-70)

  @Test
  void aUsablePrimaryKeyServesTheTurnWithTheModelPinnedForItsProvider() throws Exception {
    JsonNode answer = ask("turn-1", THEN, 200);

    assertThat(answer.get("credential_scope").asText()).isEqualTo("STUDENT");
    assertThat(answer.get("model").asText()).isEqualTo("openai-model");
    assertThat(answer.has("skipped_keys")).isFalse();
    assertThat(calls(PRIMARY_SECRET)).hasSize(1);
    assertThat(calls(BACKUP_SECRET)).isEmpty();
    assertThat(calls(SYSTEM_SECRET)).isEmpty();
    assertThat(turnRow("turn-1")).containsEntry("key_role", "PRIMARY").containsEntry("skipped_keys", "[]");
    assertThat(routingReasons()).contains("STUDENT").doesNotContain("STUDENT_BACKUP");
  }

  @Test
  void aFailedPrimaryMovesOnlyTheNextTurnToTheBackupAndTheErrorSaysSo() throws Exception {
    fails(PRIMARY_SECRET, 401);

    JsonNode failure = ask("turn-1", THEN, 424);

    assertThat(failure.get("reason").asText()).isEqualTo("STUDENT_KEY_INVALID");
    assertThat(failure.get("next_turn_source").asText()).isEqualTo("STUDENT_BACKUP");
    assertThat(turnRow("turn-1")).containsEntry("next_turn_source", "STUDENT_BACKUP");
    // Another step of the same turn does not move to the backup key.
    ask("turn-1", THEN, 424);
    assertThat(calls(BACKUP_SECRET)).isEmpty();
    JsonNode next = ask("turn-2", THEN, 200);
    assertThat(next.get("credential_scope").asText()).isEqualTo("STUDENT");
    assertThat(next.get("model").asText()).isEqualTo("gemini-model");
    assertThat(modelSentWith(BACKUP_SECRET)).isEqualTo("gemini-model");
    assertThat(turnRow("turn-2")).containsEntry("key_role", "BACKUP");
    assertThat(routingReasons()).contains("STUDENT_BACKUP");
  }

  @Test
  void bothKeysFailedWithTheMixedModeFallToThePlatformAndLogItAsAFallback() throws Exception {
    fails(PRIMARY_SECRET, 401);
    fails(BACKUP_SECRET, 401);

    assertThat(ask("turn-1", THEN, 424).get("next_turn_source").asText()).isEqualTo("STUDENT_BACKUP");
    JsonNode second = ask("turn-2", THEN, 424);
    assertThat(second.get("next_turn_source").asText()).isEqualTo("SYSTEM");

    JsonNode third = ask("turn-3", THEN, 200);
    assertThat(third.get("credential_scope").asText()).isEqualTo("SYSTEM");
    assertThat(third.get("model").asText()).isEqualTo("sys-model");
    assertThat(routingReasons()).contains("STUDENT_FALLBACK");
    assertThat(turnRow("turn-3").get("skipped_keys")).isNotNull();
    assertThat(keyRow("openai")).containsEntry("status", "FAILING");
    assertThat(keyRow(backupProvider())).containsEntry("status", "FAILING");
  }

  @Test
  void bothKeysFailedWithTheStrictModeCutTheAssistantAndSayNone() throws Exception {
    policy(ONLY);
    pin("openai", "code_agent", openaiCode, "openai-model");
    pin(backupProvider(), "code_agent", geminiCode, "gemini-model");
    fails(PRIMARY_SECRET, 401);
    fails(BACKUP_SECRET, 401);

    assertThat(ask("turn-1", ONLY, 424).get("next_turn_source").asText()).isEqualTo("STUDENT_BACKUP");
    JsonNode second = ask("turn-2", ONLY, 424);
    assertThat(second.get("next_turn_source").asText()).isEqualTo("NONE");

    JsonNode third = ask("turn-3", ONLY, 424);
    assertThat(third.get("next_turn_source").asText()).isEqualTo("NONE");
    assertThat(third.get("reason").asText()).isEqualTo("STUDENT_KEY_INVALID");
    assertThat(third.get("skipped_keys").size()).isEqualTo(2);
    assertThat(calls(SYSTEM_SECRET)).isEmpty();
  }

  @Test
  void aGenericFailureKeepsTheKeyActiveAndStillMovesTheNextTurnToTheBackup() throws Exception {
    fails(PRIMARY_SECRET, 503);

    JsonNode failure = ask("turn-1", THEN, 424);

    assertThat(failure.get("reason").asText()).isEqualTo("STUDENT_KEY_FAILED");
    assertThat(failure.get("next_turn_source").asText()).isEqualTo("STUDENT_BACKUP");
    assertThat(keyRow("openai")).containsEntry("status", "ACTIVE").containsEntry("consecutive_failures", 1);
    assertThat(ask("turn-2", THEN, 200).get("model").asText()).isEqualTo("gemini-model");
  }

  @Test
  void aGenericFailureOfTheOnlyKeyOfTheStrictModeIsRetriedBecauseTheKeyIsStillActive() throws Exception {
    policy(ONLY);
    pin("openai", "code_agent", openaiCode, "openai-model");
    jdbc.update("delete from llm.student_assistant_key where student_id = ? and provider = ?", student,
        backupProvider());
    fails(PRIMARY_SECRET, 503);

    JsonNode failure = ask("turn-1", ONLY, 424);

    assertThat(failure.get("next_turn_source").asText()).isEqualTo("STUDENT_PRIMARY");
    recovers(PRIMARY_SECRET);
    assertThat(ask("turn-2", ONLY, 200).get("credential_scope").asText()).isEqualTo("STUDENT");
  }

  // Tests: both orders of two steps of the same turn finishing (AC-6)

  @Test
  void aSuccessAfterAFailureOfTheSameTurnDoesNotUndoTheFailureNorItsNextSource() throws Exception {
    fails(PRIMARY_SECRET, 401);
    JsonNode failure = ask("turn-1", THEN, 424);
    assertThat(failure.get("next_turn_source").asText()).isEqualTo("STUDENT_BACKUP");
    recovers(PRIMARY_SECRET);

    // The late step of the turn still runs on the key the turn pinned and succeeds.
    ask("turn-1", THEN, 200);

    assertThat(keyRow("openai")).containsEntry("status", "FAILING");
    assertThat(turnRow("turn-1")).containsEntry("next_turn_source", "STUDENT_BACKUP");
    assertThat(ask("turn-2", THEN, 200).get("model").asText()).isEqualTo("gemini-model");
  }

  @Test
  void aFailureAfterASuccessOfTheSameTurnRecordsItsNextSource() throws Exception {
    ask("turn-1", THEN, 200);
    assertThat(turnRow("turn-1").get("next_turn_source")).isNull();
    fails(PRIMARY_SECRET, 401);

    JsonNode failure = ask("turn-1", THEN, 424);

    assertThat(failure.get("next_turn_source").asText()).isEqualTo("STUDENT_BACKUP");
    assertThat(keyRow("openai")).containsEntry("status", "FAILING");
    assertThat(ask("turn-2", THEN, 200).get("model").asText()).isEqualTo("gemini-model");
  }

  @Test
  void aKeyThatRecoveredBetweenTurnsWinsOverTheSourceTheFailureHadPromised() throws Exception {
    fails(PRIMARY_SECRET, 503);
    assertThat(ask("turn-1", THEN, 424).get("next_turn_source").asText()).isEqualTo("STUDENT_BACKUP");
    recovers(PRIMARY_SECRET);
    // A successful connection test of the student resets the failures of the key.
    jdbc.update("update llm.student_assistant_key set consecutive_failures = 0, last_failure_reason = null,"
        + " last_failure_at = null where student_id = ? and provider = 'openai'", student);

    JsonNode next = ask("turn-2", THEN, 200);

    assertThat(next.get("model").asText()).isEqualTo("openai-model");
    assertThat(turnRow("turn-2")).containsEntry("key_role", "PRIMARY");
  }

  @Test
  void aPolicyThatChangedBetweenTurnsWinsOverTheSourceTheFailureHadPromised() throws Exception {
    fails(PRIMARY_SECRET, 401);
    assertThat(ask("turn-1", THEN, 424).get("next_turn_source").asText()).isEqualTo("STUDENT_BACKUP");
    policy("SYSTEM_ONLY");

    JsonNode next = ask("turn-2", THEN, 200);

    assertThat(next.get("credential_scope").asText()).isEqualTo("SYSTEM");
    assertThat(calls(BACKUP_SECRET)).isEmpty();
    assertThat(routingReasons()).doesNotContain("STUDENT_FALLBACK");
  }

  // Tests: keys that are skipped (AC-72, AC-73, AC-74)

  @Test
  void aKeyOfAProviderTheCourseDoesNotAdmitIsSkippedAndTheBackupServesFromTheFirstTurn() throws Exception {
    unpin("openai", "code_agent");
    unpin("openai", "tutor");

    JsonNode answer = ask("turn-1", THEN, 200);

    assertThat(answer.get("model").asText()).isEqualTo("gemini-model");
    assertThat(answer.get("credential_scope").asText()).isEqualTo("STUDENT");
    assertThat(answer.get("skipped_keys")).hasSize(1);
    assertThat(answer.get("skipped_keys").get(0).get("provider").asText()).isEqualTo("openai");
    assertThat(answer.get("skipped_keys").get(0).get("reason").asText()).isEqualTo("provider_not_admitted");
    assertThat(calls(PRIMARY_SECRET)).isEmpty();
    assertThat(routingReasons()).contains("STUDENT_BACKUP");
    assertThat(turnRow("turn-1").get("skipped_keys").toString()).contains("provider_not_admitted")
        .doesNotContain("sk-");
  }

  @Test
  void theUsageEventOfTheStreamCarriesTheSkippedKeys() throws Exception {
    unpin("openai", "code_agent");
    unpin("openai", "tutor");

    String events = stream(body("ASSISTED", "turn-1", THEN));

    assertThat(events).contains("event:usage").contains("\"skipped_keys\":[{\"provider\":\"openai\","
        + "\"reason\":\"provider_not_admitted\"}]").contains("\"credential_scope\":\"STUDENT\"");
  }

  @Test
  void theSocraticLevelNeverUsesTheStudentKey() throws Exception {
    healthyClassifier();

    JsonNode socratic = step(body("SOCRATIC_TUTOR", "turn-1", THEN), 200);
    JsonNode agent = step(body("AGENT", "turn-2", THEN), 200);

    assertThat(socratic.get("credential_scope").asText()).isEqualTo("SYSTEM");
    assertThat(socratic.path("skipped_keys").size()).isZero();
    assertThat(agent.get("credential_scope").asText()).isEqualTo("STUDENT");
    assertThat(agent.get("model").asText()).isEqualTo("openai-model");
  }

  @Test
  void withNoKeyAdmittedTheStrictModeIs424WithNoNextSourceAndNeverCallsAnyone() throws Exception {
    policy(ONLY);
    pin("openai", "code_agent", openaiCode, "openai-model");
    unpin("openai", "code_agent");

    JsonNode failure = ask("turn-1", ONLY, 424);

    assertThat(failure.get("reason").asText()).isEqualTo("STUDENT_KEY_REQUIRED");
    assertThat(failure.get("next_turn_source").asText()).isEqualTo("NONE");
    assertThat(failure.get("skipped_keys")).hasSize(2);
    assertThat(PROVIDER.getAllServeEvents()).isEmpty();
  }

  @Test
  void aModelTheAdminDisabledIsNeverCalledAndTheKeyIsSkipped() throws Exception {
    // Otro modelo marcado mantiene admitido a OpenAI: lo que el ADMIN quita es solo el modelo fijado.
    UUID otherOpenAi = ByokCatalogSeed.openAi(jdbc, TEACHER);
    jdbc.update("delete from llm.byok_enabled_model where deployment_id = ?", openaiCode);

    JsonNode answer = ask("turn-1", THEN, 200);
    ByokCatalogSeed.withdraw(jdbc, otherOpenAi);

    assertThat(answer.get("model").asText()).isEqualTo("gemini-model");
    assertThat(answer.get("skipped_keys").get(0).get("reason").asText()).isEqualTo("no_model_for_function");
    assertThat(calls(PRIMARY_SECRET)).isEmpty();
  }

  @Test
  void theOrderOfTheStudentDecidesNotThePositionOfTheModelsOfTheCourse() throws Exception {
    jdbc.update("update llm.course_student_key_model set position = 5 where course_cohort_id = ?"
        + " and provider = 'openai'", course);
    jdbc.update("update llm.course_student_key_model set position = 0 where course_cohort_id = ?"
        + " and provider = ?", course, backupProvider());
    assertThat(ask("turn-1", THEN, 200).get("model").asText()).isEqualTo("openai-model");

    jdbc.update("update llm.student_assistant_key set priority = priority + 10 where student_id = ?", student);
    jdbc.update("update llm.student_assistant_key set priority = 1 where student_id = ? and provider = ?",
        student, backupProvider());
    jdbc.update("update llm.student_assistant_key set priority = 2 where student_id = ? and provider = 'openai'",
        student);

    JsonNode reordered = ask("turn-2", THEN, 200);

    assertThat(reordered.get("model").asText()).isEqualTo("gemini-model");
    assertThat(turnRow("turn-2")).containsEntry("key_role", "PRIMARY");
  }

  @Test
  void aKeyWithoutQuotaThatWaitedEnoughIsUsedAgainAndOneThatDidNotIsSkipped() throws Exception {
    jdbc.update("update llm.student_assistant_key set status = 'FAILING', last_failure_reason = 'STUDENT_KEY_QUOTA',"
        + " last_failure_at = ? where student_id = ? and provider = 'openai'",
        Timestamp.from(Instant.now()), student);

    JsonNode waiting = ask("turn-1", THEN, 200);

    assertThat(waiting.get("model").asText()).isEqualTo("gemini-model");
    assertThat(waiting.get("skipped_keys").get(0).get("reason").asText()).isEqualTo("quota_cooldown");
    jdbc.update("update llm.student_assistant_key set last_failure_at = ? where student_id = ?"
        + " and provider = 'openai'", Timestamp.from(Instant.now().minusSeconds(86_400)), student);

    assertThat(ask("turn-2", THEN, 200).get("model").asText()).isEqualTo("openai-model");
  }

  // Tests: the gate

  @Test
  void aRejectionOfTheGateNeverTouchesTheKeysNorPinsTheTurn() throws Exception {
    jdbc.update("insert into llm.function_availability_policy(organization_id,function,mode,updated_by,updated_at)"
        + " values (?,'code_agent','OFF',?,now())"
        + " on conflict (organization_id, function) do update set mode = excluded.mode", TestOrganization.ID, TEACHER);

    MockHttpServletResponse response = mvc.perform(call(body("ASSISTED", "turn-1", THEN))).andReturn().getResponse();

    assertThat(response.getStatus()).isEqualTo(409);
    assertThat(keyRow("openai")).containsEntry("status", "ACTIVE").containsEntry("consecutive_failures", 0);
    assertThat(keyRow(backupProvider())).containsEntry("status", "ACTIVE").containsEntry("consecutive_failures", 0);
    assertThat(jdbc.queryForObject("select count(*) from llm.assistant_turn_credential where student_id = ?",
        Integer.class, student)).isZero();
    assertThat(PROVIDER.getAllServeEvents()).isEmpty();
  }
}
