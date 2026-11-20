package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentEndpointCheckPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService.ConnectionResult;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentAssistantKeyService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** La key propia del alumno para el asistente (BYOK) de punta a punta contra Postgres: se prueba
 * antes de guardarse, vive en el almacén de claves y no vuelve nunca en una respuesta ni en un log.
 * El proveedor real se reemplaza por una prueba de conexión simulada. */
@Transactional
@org.springframework.test.context.TestPropertySource(properties = "llm.student-keys.admitted-providers=openai,gemini")
class StudentAssistantKeyIT extends AbstractIntegrationIT {
  private static final String ROUTE = "/api/llm/me/assistant-key";
  private static final String RAW_KEY = "sk-test-RAWSECRET-1234567890abcdef";
  private static final String GEMINI_KEY = "AIzaGEMINISECRET-1234567890abcd";
  private static final String CONSENT = "byok-v1";

  @MockitoSpyBean private ProviderCredentialAdminService connection;
  @MockitoSpyBean private StudentAssistantKeyPort keys;
  @MockitoSpyBean private StudentEndpointCheckPort endpoints;
  @org.springframework.beans.factory.annotation.Autowired private StudentAssistantKeyService service;
  @org.springframework.beans.factory.annotation.Autowired private OrganizationScopeContext organizations;

  private final UUID ana = UUID.randomUUID();
  private final UUID beto = UUID.randomUUID();
  private ListAppender<ILoggingEvent> logs;

  @BeforeEach
  void captureLogs() {
    logs = new ListAppender<>();
    logs.start();
    ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).addAppender(logs);
    ByokCatalogSeed.openAiAndGemini(jdbc, TEACHER);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    providerAccepts();
  }

  @AfterEach
  void releaseLogs() {
    ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).detachAppender(logs);
  }

  private void providerAccepts() {
    doReturn(new ConnectionResult(12, List.of())).when(connection)
        .testConnection(eq("openai-compatible"), anyMap(), anyMap());
    doReturn(new ConnectionResult(15, List.of())).when(connection).testConnection(eq("gemini"), anyMap(), anyMap());
  }

  private void providerRejects(ProviderException failure) {
    doThrow(failure).when(connection).testConnection(eq("openai-compatible"), anyMap(), anyMap());
  }

  private static MockHttpServletRequestBuilder student(UUID user, MockHttpServletRequestBuilder request) {
    return GatewayHeaders.humanAs(user, "STUDENT").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode call(UUID user, MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(student(user, request)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String content = response.getContentAsString();
    assertThat(content).doesNotContain(RAW_KEY);
    return content.isEmpty() ? json.nullNode() : json.readTree(content);
  }

  private static String save(String key, String version, boolean accepted) {
    return "{\"api_key\":\"" + key + "\",\"consent_version\":\"" + version + "\",\"consent_accepted\":" + accepted + "}";
  }

  private int storedRows() {
    return jdbc.queryForObject("select count(*) from llm.student_assistant_key where student_id in (?, ?)",
        Integer.class, ana, beto);
  }

  @Test
  void rejectedDestinationFailsBeforeTheProbeOrSave() throws Exception {
    doThrow(new ProviderException("STUDENT_ENDPOINT_NOT_ALLOWED", "denied", null,
        ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION)))
        .when(endpoints).requireStudentEndpoint(eq("openai-compatible"), anyMap());
    JsonNode problem = call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 424);
    assertThat(problem.get("reason").asText()).isEqualTo("STUDENT_KEY_FAILED");
    org.mockito.Mockito.verify(connection, org.mockito.Mockito.never()).testConnection(any(), anyMap(), anyMap());
    assertThat(storedRows()).isZero();
  }

  @Test
  void savingTheKeyStoresItMaskedAndNeverEchoesItNorLogsIt() throws Exception {
    JsonNode saved = call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);

    assertThat(saved.get("provider").asText()).isEqualTo("openai");
    assertThat(saved.get("status").asText()).isEqualTo("ACTIVE");
    assertThat(saved.get("masked_key").asText()).startsWith("sk-t").endsWith("cdef").doesNotContain("RAWSECRET");
    assertThat(saved.get("consent_version").asText()).isEqualTo(CONSENT);
    assertThat(saved.has("last_failure_reason")).isTrue();
    assertThat(saved.get("last_failure_reason").isNull()).isTrue();
    var credential = jdbc.queryForMap("select c.scope::text scope, c.owner_user_id, c.course_cohort_id, c.organization_id,"
        + " c.public_configuration::text config, c.secret_mask from llm.provider_credentials c"
        + " join llm.student_assistant_key k on k.credential_id = c.id where k.student_id = ?", ana);
    assertThat(credential.get("scope")).isEqualTo("STUDENT");
    assertThat(credential.get("owner_user_id")).isEqualTo(ana);
    assertThat(credential.get("course_cohort_id")).isNull();
    assertThat(credential.get("organization_id")).isEqualTo(TestOrganization.ID);
    assertThat((String) credential.get("config")).contains("https://api.openai.com/v1");
    assertThat(jdbc.queryForObject("select count(*) from llm.provider_credentials where encrypted_secrets is not null"
        + " and secret_mask like '%RAWSECRET%'", Integer.class)).isZero();
    assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage).noneMatch(line -> line.contains(RAW_KEY));
    assertThat(logs.list).extracting(ILoggingEvent::getThrowableProxy).allSatisfy(proxy -> {
      if (proxy != null) {
        assertThat(proxy.getMessage()).doesNotContain(RAW_KEY);
      }
    });
  }

  @Test
  void theOverviewListsAdmittedProvidersAndOnlyMaskedKeys() throws Exception {
    call(ana, put(ROUTE + "/gemini").content(save(GEMINI_KEY, CONSENT, true)), 200);

    JsonNode overview = call(ana, get(ROUTE), 200);

    assertThat(overview.get("consent_version").asText()).isEqualTo(CONSENT);
    assertThat(overview.get("admitted_providers")).hasSize(2);
    assertThat(overview.get("admitted_providers").get(0).get("provider").asText()).isEqualTo("openai");
    assertThat(overview.get("admitted_providers").get(0).get("label").asText()).isEqualTo("OpenAI");
    assertThat(overview.get("admitted_providers").get(1).get("label").asText()).isEqualTo("Google Gemini");
    assertThat(overview.get("keys")).hasSize(1);
    assertThat(overview.get("keys").get(0).get("provider").asText()).isEqualTo("gemini");
    assertThat(overview.toString()).doesNotContain("apiKey").doesNotContain("api_key");
  }

  @Test
  void aStudentNeverSeesTheKeyOfAnotherStudent() throws Exception {
    call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);

    assertThat(call(beto, get(ROUTE), 200).get("keys")).isEmpty();
    call(beto, delete(ROUTE + "/openai"), 404);
    call(beto, post(ROUTE + "/openai/connection-test"), 404);
    assertThat(call(ana, get(ROUTE), 200).get("keys")).hasSize(1);
  }

  @Test
  void everyStudentCanStoreTheirKeyForTheSameProvider() throws Exception {
    call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);
    call(beto, put(ROUTE + "/openai").content(save("sk-test-BETOSECRET-5555555555aaaa", CONSENT, true)), 200);
    call(beto, put(ROUTE + "/gemini").content(save("AIzaBETOSECRET-5555555555bbbb", CONSENT, true)), 200);

    assertThat(call(ana, get(ROUTE), 200).get("keys")).hasSize(1);
    assertThat(call(beto, get(ROUTE), 200).get("keys")).hasSize(2);
    assertThat(storedRows()).isEqualTo(3);
  }

  @Test
  void savingAgainRotatesTheSameCredential() throws Exception {
    call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);
    UUID first = jdbc.queryForObject("select credential_id from llm.student_assistant_key where student_id = ?",
        UUID.class, ana);

    JsonNode rotated = call(ana, put(ROUTE + "/openai").content(save("sk-test-OTHERSECRET-0987654321zyxw", CONSENT, true)), 200);

    assertThat(rotated.get("rotated_at").isNull()).isFalse();
    assertThat(rotated.get("masked_key").asText()).endsWith("zyxw");
    assertThat(jdbc.queryForObject("select credential_id from llm.student_assistant_key where student_id = ?",
        UUID.class, ana)).isEqualTo(first);
    assertThat(storedRows()).isEqualTo(1);
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void failedVersionUpdateRollsBackCredentialRotation() throws Exception {
    call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);
    UUID keyId = jdbc.queryForObject("select id from llm.student_assistant_key where student_id = ?", UUID.class, ana);
    String query = "select c.secret_mask, c.encrypted_secrets, c.secret_nonce, k.secret_version"
        + " from llm.provider_credentials c join llm.student_assistant_key k on k.credential_id = c.id"
        + " where k.id = ?";
    var before = jdbc.queryForMap(query, keyId);
    try (var binding = organizations.bindOrganization(TestOrganization.ID)) {
      doThrow(new org.springframework.dao.DataAccessResourceFailureException("markRotated failed")).when(keys).markRotated(any(), any(), any());

      assertThatThrownBy(() -> service.save(ana, new StudentAssistantKeyService.SaveCommand(
          "openai", "sk-test-OTHERSECRET-0987654321zyxw", CONSENT, true)))
          .isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class).hasMessage("markRotated failed");

      var after = jdbc.queryForMap(query, keyId);
      assertThat(after.get("secret_mask")).isEqualTo(before.get("secret_mask"));
      assertThat((byte[]) after.get("encrypted_secrets")).isEqualTo((byte[]) before.get("encrypted_secrets"));
      assertThat((byte[]) after.get("secret_nonce")).isEqualTo((byte[]) before.get("secret_nonce"));
      assertThat(after.get("secret_version")).isEqualTo(before.get("secret_version"));
    } finally {
      keys.delete(keyId);
    }
  }

  @Test
  void withoutTheCurrentConsentNothingIsStored() throws Exception {
    JsonNode missing = call(ana, put(ROUTE + "/openai").content("{\"api_key\":\"" + RAW_KEY + "\"}"), 422);
    JsonNode declined = call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, false)), 422);
    JsonNode old = call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, "byok-v0", true)), 422);

    for (JsonNode problem : List.of(missing, declined, old)) {
      assertThat(problem.get("reason").asText()).isEqualTo("STUDENT_KEY_CONSENT_REQUIRED");
      assertThat(problem.get("code").asText()).isEqualTo("LLM_STUDENT_KEY");
    }
    assertThat(storedRows()).isZero();
  }

  @Test
  void aBodyWithExtraFieldsIsRejected() throws Exception {
    String body = "{\"api_key\":\"" + RAW_KEY + "\",\"consent_version\":\"" + CONSENT
        + "\",\"consent_accepted\":true,\"base_url\":\"https://evil.example\"}";

    call(ana, put(ROUTE + "/openai").content(body), 400);
    call(ana, put(ROUTE + "/openai").content(body.replace("base_url", "configuration")), 400);
    call(ana, post(ROUTE + "/openai/connection-test").content("{\"api_key\":\"" + RAW_KEY + "\",\"base_url\":\"x\"}"),
        400);

    assertThat(storedRows()).isZero();
  }

  @Test
  void anUnknownOrNotAdmittedProviderDoesNotExist() throws Exception {
    for (String provider : List.of("anthropic", "groq", "OPENAI-COMPATIBLE")) {
      call(ana, put(ROUTE + "/" + provider).content(save(RAW_KEY, CONSENT, true)), 404);
      call(ana, delete(ROUTE + "/" + provider), 404);
    }
    assertThat(storedRows()).isZero();
  }

  @Test
  void aKeyTheProviderRejectsIsNotStoredAndTheReasonIsClassified() throws Exception {
    providerRejects(new ProviderException("PROVIDER_HTTP_401", "Incorrect API key provided: " + RAW_KEY, null,
        ProviderFailure.http(401)));
    JsonNode denied = call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 424);
    providerRejects(new ProviderException("PROVIDER_HTTP_429", "You exceeded your current quota", null,
        ProviderFailure.http(429)));
    JsonNode quota = call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 424);
    providerRejects(new ProviderException("TIMEOUT", "boom", null, ProviderFailure.of(ProviderFailureCategory.TIMEOUT)));
    JsonNode failed = call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 424);

    assertThat(denied.get("reason").asText()).isEqualTo("STUDENT_KEY_INVALID");
    assertThat(quota.get("reason").asText()).isEqualTo("STUDENT_KEY_QUOTA");
    assertThat(failed.get("reason").asText()).isEqualTo("STUDENT_KEY_FAILED");
    assertThat(denied.get("code").asText()).isEqualTo("LLM_STUDENT_KEY");
    assertThat(denied.get("detail").asText()).doesNotContain("Incorrect").doesNotContain("quota");
    assertThat(storedRows()).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.provider_credentials where scope::text = 'STUDENT'"
        + " and owner_user_id in (?, ?)", Integer.class, ana, beto)).isZero();
  }

  @Test
  void aFailedRotationKeepsTheCurrentKey() throws Exception {
    call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);
    providerRejects(new ProviderException("PROVIDER_HTTP_401", "bad", null, ProviderFailure.http(401)));

    call(ana, put(ROUTE + "/openai").content(save("sk-test-OTHERSECRET-0987654321zyxw", CONSENT, true)), 424);

    assertThat(call(ana, get(ROUTE), 200).get("keys").get(0).get("masked_key").asText()).endsWith("cdef");
  }

  @Test
  void theConnectionTestOfAStoredKeyUpdatesItsStatus() throws Exception {
    call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);
    providerRejects(new ProviderException("PROVIDER_HTTP_429", "limit", null, ProviderFailure.http(429)));

    JsonNode failing = call(ana, post(ROUTE + "/openai/connection-test"), 424);
    JsonNode afterFailure = call(ana, get(ROUTE), 200).get("keys").get(0);
    providerAccepts();
    JsonNode ok = call(ana, post(ROUTE + "/openai/connection-test"), 200);
    JsonNode afterSuccess = call(ana, get(ROUTE), 200).get("keys").get(0);

    assertThat(failing.get("reason").asText()).isEqualTo("STUDENT_KEY_QUOTA");
    assertThat(afterFailure.get("status").asText()).isEqualTo("FAILING");
    assertThat(afterFailure.get("last_failure_reason").asText()).isEqualTo("STUDENT_KEY_QUOTA");
    assertThat(afterFailure.get("last_failure_at").isNull()).isFalse();
    assertThat(ok.get("ok").asBoolean()).isTrue();
    assertThat(ok.get("latency_ms").isNumber()).isTrue();
    assertThat(afterSuccess.get("status").asText()).isEqualTo("ACTIVE");
    assertThat(afterSuccess.get("last_failure_reason").isNull()).isTrue();
  }

  @Test
  void theConnectionTestOfANewKeyStoresNothing() throws Exception {
    JsonNode ok = call(ana, post(ROUTE + "/gemini/connection-test").content("{\"api_key\":\"" + GEMINI_KEY + "\"}"), 200);

    assertThat(ok.get("ok").asBoolean()).isTrue();
    assertThat(storedRows()).isZero();
    providerRejects(new ProviderException("PROVIDER_HTTP_401", "bad", null, ProviderFailure.http(401)));
    call(ana, post(ROUTE + "/openai/connection-test").content("{\"api_key\":\"" + RAW_KEY + "\"}"), 424);
    assertThat(storedRows()).isZero();
  }

  @Test
  void deletingTheKeyRemovesTheCredentialAndTheRow() throws Exception {
    call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);
    UUID credential = jdbc.queryForObject("select credential_id from llm.student_assistant_key where student_id = ?",
        UUID.class, ana);

    call(ana, delete(ROUTE + "/openai"), 204);

    assertThat(storedRows()).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.provider_credentials where id = ?", Integer.class,
        credential)).isZero();
    call(ana, delete(ROUTE + "/openai"), 404);
    assertThat(call(ana, get(ROUTE), 200).get("keys")).isEmpty();
  }

  @Test
  void aStudentKeyDoesNotAppearAmongTheTeacherPersonalKeys() throws Exception {
    call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);

    var response = mvc.perform(GatewayHeaders.humanAs(ana, "PROFESSOR").apply(get("/api/llm/me/provider-credentials"))
        .header("X-Organization-Id", TestOrganization.ID.toString())).andReturn().getResponse();

    assertThat(response.getContentAsString()).doesNotContain("Asistente").doesNotContain("sk-t");
  }

  @Test
  void onlyStudentsManageTheirAssistantKey() throws Exception {
    var response = mvc.perform(GatewayHeaders.humanAs(ana, "PROFESSOR").apply(get(ROUTE))
        .header("X-Organization-Id", TestOrganization.ID.toString())).andReturn().getResponse();

    assertThat(response.getStatus()).isEqualTo(403);
  }

  private JsonNode keysOf(UUID user) throws Exception {
    return call(user, get(ROUTE), 200).get("keys");
  }

  private static String order(String... providers) {
    return "{\"providers\":[" + String.join(",", java.util.Arrays.stream(providers).map(p -> "\"" + p + "\"").toList())
        + "]}";
  }

  private void saveBoth(UUID user) throws Exception {
    call(user, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);
    call(user, put(ROUTE + "/gemini").content(save(GEMINI_KEY, CONSENT, true)), 200);
  }

  @Test
  void theFirstKeyStoredIsThePrimaryAndTheSecondTheBackup() throws Exception {
    JsonNode first = call(ana, put(ROUTE + "/gemini").content(save(GEMINI_KEY, CONSENT, true)), 200);
    JsonNode second = call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);

    assertThat(first.get("priority").asInt()).isEqualTo(1);
    assertThat(second.get("priority").asInt()).isEqualTo(2);
    JsonNode keys = keysOf(ana);
    assertThat(keys.get(0).get("provider").asText()).isEqualTo("gemini");
    assertThat(keys.get(1).get("provider").asText()).isEqualTo("openai");
    assertThat(keys.get(1).get("priority").asInt()).isEqualTo(2);
  }

  @Test
  void theOrderChangesWithoutReloadingTheKeysAndTheOverviewFollowsIt() throws Exception {
    saveBoth(ana);
    var before = jdbc.queryForList("select provider, credential_id, secret_version from llm.student_assistant_key"
        + " where student_id = ? order by provider", ana);

    JsonNode swapped = call(ana, put(ROUTE + "/order").content(order("gemini", "openai")), 200);

    assertThat(swapped.get("keys").get(0).get("provider").asText()).isEqualTo("gemini");
    assertThat(swapped.get("keys").get(0).get("priority").asInt()).isEqualTo(1);
    assertThat(swapped.get("keys").get(1).get("provider").asText()).isEqualTo("openai");
    assertThat(swapped.get("admitted_providers")).hasSize(2);
    assertThat(jdbc.queryForList("select provider, credential_id, secret_version from llm.student_assistant_key"
        + " where student_id = ? order by provider", ana)).isEqualTo(before);
    call(ana, put(ROUTE + "/order").content(order("openai", "gemini")), 200);
    assertThat(keysOf(ana).get(0).get("provider").asText()).isEqualTo("openai");
  }

  @Test
  void aListThatDoesNotMatchTheStoredKeysIsRejected() throws Exception {
    saveBoth(ana);
    call(beto, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);

    for (String body : List.of(order("openai"), order("openai", "openai"), order("openai", "gemini", "openai"),
        order("openai", "anthropic"), order(), "{}", "{\"providers\":[null,\"openai\"]}")) {
      JsonNode problem = call(ana, put(ROUTE + "/order").content(body), 422);
      assertThat(problem.get("code").asText()).isEqualTo("VALIDATION_ERROR");
      assertThat(problem.get("errors").get(0).get("field").asText()).isEqualTo("providers");
    }
    call(beto, put(ROUTE + "/order").content(order("openai", "gemini")), 422);
    call(ana, put(ROUTE + "/order").content("{\"providers\":[\"openai\",\"gemini\"],\"extra\":1}"), 400);
    assertThat(keysOf(ana).get(0).get("provider").asText()).isEqualTo("openai");
  }

  @Test
  void deletingThePrimaryPromotesTheBackup() throws Exception {
    saveBoth(ana);

    call(ana, delete(ROUTE + "/openai"), 204);

    JsonNode keys = keysOf(ana);
    assertThat(keys).hasSize(1);
    assertThat(keys.get(0).get("provider").asText()).isEqualTo("gemini");
    assertThat(keys.get(0).get("priority").asInt()).isEqualTo(1);
    call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);
    assertThat(keysOf(ana).get(1).get("provider").asText()).isEqualTo("openai");
  }

  @Test
  void rotatingBumpsTheSecretVersionAndKeepsThePriority() throws Exception {
    saveBoth(ana);
    int before = jdbc.queryForObject("select secret_version from llm.student_assistant_key where student_id = ?"
        + " and provider = 'gemini'", Integer.class, ana);

    JsonNode rotated = call(ana, put(ROUTE + "/gemini").content(save("AIzaOTHERSECRET-0987654321zyxw", CONSENT, true)),
        200);

    assertThat(rotated.get("priority").asInt()).isEqualTo(2);
    assertThat(jdbc.queryForObject("select secret_version from llm.student_assistant_key where student_id = ?"
        + " and provider = 'gemini'", Integer.class, ana)).isEqualTo(before + 1);
  }

  @Test
  void aKeyOfAnotherOrganizationDoesNotExistForTheStudent() throws Exception {
    UUID otherOrganization = UUID.randomUUID();
    var encrypted = crypto.encrypt("{}");
    keys.insert(new StudentAssistantKeyPort.NewKey(UUID.randomUUID(), otherOrganization, ana, "openai",
        new StudentAssistantKeyPort.NewCredential(UUID.randomUUID(), "openai-compatible", "Asistente", java.util.Map.of(),
            new ProviderSecretStorePort.LocalSecret(encrypted.value(), encrypted.nonce()), "sk-t••••cdef"),
        CONSENT, java.time.Instant.parse("2026-11-12T10:00:00Z")));

    assertThat(keysOf(ana)).isEmpty();
    call(ana, delete(ROUTE + "/openai"), 404);
    call(ana, post(ROUTE + "/openai/connection-test"), 404);
    call(ana, put(ROUTE + "/order").content(order("openai")), 422);
  }

  @Test
  void fiveFailedConnectionTestsSuspendTheKeyAndASuccessfulOneReactivatesIt() throws Exception {
    call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);
    providerRejects(new ProviderException("PROVIDER_HTTP_401", "bad", null, ProviderFailure.http(401)));

    for (int attempt = 1; attempt <= 5; attempt++) {
      call(ana, post(ROUTE + "/openai/connection-test"), 424);
    }

    JsonNode suspended = keysOf(ana).get(0);
    assertThat(suspended.get("status").asText()).isEqualTo("SUSPENDED");
    assertThat(jdbc.queryForObject("select suspended_at is not null from llm.student_assistant_key where student_id = ?",
        Boolean.class, ana)).isTrue();
    providerAccepts();
    call(ana, post(ROUTE + "/openai/connection-test"), 200);
    JsonNode again = keysOf(ana).get(0);
    assertThat(again.get("status").asText()).isEqualTo("ACTIVE");
    assertThat(jdbc.queryForMap("select consecutive_failures, suspended_at from llm.student_assistant_key"
        + " where student_id = ?", ana)).containsEntry("consecutive_failures", 0).containsEntry("suspended_at", null);
  }

  @Test
  void rotatingASuspendedKeyActivatesIt() throws Exception {
    call(ana, put(ROUTE + "/openai").content(save(RAW_KEY, CONSENT, true)), 200);
    jdbc.update("update llm.student_assistant_key set status = 'SUSPENDED', consecutive_failures = 5,"
        + " suspended_at = now() where student_id = ?", ana);
    assertThat(keysOf(ana).get(0).get("status").asText()).isEqualTo("SUSPENDED");

    call(ana, put(ROUTE + "/openai").content(save("sk-test-OTHERSECRET-0987654321zyxw", CONSENT, true)), 200);

    assertThat(keysOf(ana).get(0).get("status").asText()).isEqualTo("ACTIVE");
    assertThat(jdbc.queryForObject("select consecutive_failures from llm.student_assistant_key where student_id = ?",
        Integer.class, ana)).isZero();
  }
}
