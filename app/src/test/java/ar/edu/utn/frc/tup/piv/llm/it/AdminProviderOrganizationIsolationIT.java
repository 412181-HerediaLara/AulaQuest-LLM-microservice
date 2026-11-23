package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiConsumptionRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

/** The Back Office "IA" and "Consumo de IA" screens of one organization never
 * show, change or spend another organization's keys, funds or usage. */
class AdminProviderOrganizationIsolationIT extends AbstractIntegrationIT {
  @Autowired AiConsumptionRepository consumption;
  @Autowired ProviderCredentialRepository credentials;
  @Autowired CalibrationCredentialPort calibrationCredentials;
  @Autowired ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository providerCredentials;
  @Autowired ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext organizationScope;
  @Autowired TransactionTemplate transactions;

  private static final String CREDENTIALS = "/api/llm/admin/provider-credentials";
  private static final String KEY_FUNDS = "/api/llm/admin/consumption/credentials";
  private static final String MODELS = "/api/llm/admin/model-deployments/";
  private static final String MY_KEY_SPEND = "/api/llm/me/ai-consumption/credentials";
  private static final String EVALUATORS = "/api/llm/admin/evaluator-models";
  private static final String DEPLOYMENTS = "/api/llm/admin/deployments/";
  private static final int CANDIDATE_SLOT = 3;
  private static final String PROVIDER = "org-isolation";

  private final UUID otherOrganization = UUID.randomUUID();
  private final UUID ownCourse = UUID.randomUUID();
  private final UUID otherCourse = UUID.randomUUID();
  private final List<UUID> keys = new ArrayList<>();
  private final List<UUID> deployments = new ArrayList<>();
  private UUID ownKey;
  private UUID ownCourseKey;
  private UUID otherKey;
  private UUID otherCourseKey;
  private UUID otherDeployment;

  @BeforeEach
  void seed() {
    jdbc.update("delete from llm.ai_call_log where provider = ?", PROVIDER);
    ownCourse(ownCourse);
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
        otherCourse, otherOrganization);
    ownKey = key("GLOBAL", null, TestOrganization.ID);
    otherKey = key("GLOBAL", null, otherOrganization);
    // Course keys get their course owner from the insert trigger (V218 forbids an empty one).
    ownCourseKey = key("COURSE", ownCourse, null);
    otherCourseKey = key("COURSE", otherCourse, null);
    otherDeployment = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities, evaluator_state) values (?, ?, 'fake', '1', 'fake-other', 'v1',"
        + " '{}'::jsonb, 'CANDIDATE')", otherDeployment, otherKey);
    call(ownCourse, TestOrganization.ID, ownKey, "1.00");
    call(otherCourse, otherOrganization, otherKey, "50.00");
    call(otherCourse, otherOrganization, null, "70.00");
    // Course-less usage has no organization: it must not be added to anyone's report.
    call(null, null, null, "300.00");
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.ai_call_log where provider = ?", PROVIDER);
    jdbc.update("delete from llm.model_deployments where id = ?", otherDeployment);
    for (UUID deployment : deployments) {
      jdbc.update("delete from llm.model_deployments where id = ?", deployment);
    }
    for (UUID key : keys) {
      jdbc.update("delete from llm.model_deployments where credential_id = ?", key);
      jdbc.update("delete from llm.ai_provider_funds where credential_id = ?", key);
      jdbc.update("delete from llm.provider_credentials where id = ?", key);
    }
    jdbc.update("delete from llm.course_organizations where course_id in (?, ?)", ownCourse, otherCourse);
  }

  @Test
  void providerScreenListsOnlyTheOrganizationsKeys() throws Exception {
    var listed = ids(body(mvc.perform(asHumanAdmin(get(CREDENTIALS))).andExpect(status().isOk())).path("items"), "id");

    assertThat(listed).contains(ownKey.toString()).doesNotContain(otherKey.toString());
  }

  @Test
  void consumptionScreenListsOnlyTheOrganizationsGlobalAndCourseKeys() throws Exception {
    var listed = ids(body(mvc.perform(asHumanAdmin(get(KEY_FUNDS))).andExpect(status().isOk())).path("items"),
        "credential_id");

    assertThat(listed).contains(ownKey.toString(), ownCourseKey.toString())
        .doesNotContain(otherKey.toString(), otherCourseKey.toString());
  }

  @Test
  void providerSpendIgnoresOtherOrganizationsAndCourseLessUsage() throws Exception {
    var items = body(mvc.perform(asHumanAdmin(get("/api/llm/admin/consumption/providers?include_non_ai=true")))
        .andExpect(status().isOk())).path("items");

    var spent = StreamSupport.stream(items.spliterator(), false)
        .filter(item -> PROVIDER.equals(item.path("provider_key").asText()))
        .toList();
    assertThat(spent).isEmpty();
  }

  @Test
  void reportsCountOnlyTheOrganizationsUsage() {
    var today = LocalDate.now(ZoneOffset.UTC);
    var rows = consumption.byModel(new ConsumptionFilter(today.minusDays(1), today, true), AiCallDomain.TUTOR)
        .stream().filter(row -> PROVIDER.equals(row.provider())).toList();

    assertThat(rows).singleElement().satisfies(row -> {
      assertThat(row.totals().calls()).isEqualTo(1);
      assertThat(row.totals().costUsd()).isEqualByComparingTo("1.00");
    });
  }

  @ParameterizedTest
  @ValueSource(strings = {"edit", "rotate", "remove", "test", "models", "discover", "test-model", "deployments",
      "funds", "top-up"})
  void anotherOrganizationsKeyAnswersLikeOneThatDoesNotExist(String operation) throws Exception {
    JsonNode foreign = body(mvc.perform(asHumanAdmin(request(operation, otherKey))).andExpect(status().isNotFound()));
    JsonNode missing = body(mvc.perform(asHumanAdmin(request(operation, UUID.randomUUID())))
        .andExpect(status().isNotFound()));

    assertThat(foreign.path("detail")).isEqualTo(missing.path("detail"));
    assertThat(foreign.path("code")).isEqualTo(missing.path("code"));
    assertThat(jdbc.queryForObject("select display_name from llm.provider_credentials where id = ?",
        String.class, otherKey)).isEqualTo("Otra " + otherKey);
    assertThat(jdbc.queryForObject("select state::text from llm.provider_credentials where id = ?",
        String.class, otherKey)).isEqualTo("ACTIVE");
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_provider_funds where credential_id = ?",
        Integer.class, otherKey)).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.model_deployments where credential_id = ?",
        Integer.class, otherKey)).isOne();
  }

  @Test
  void anotherOrganizationsCourseKeyIsNotReachableEither() throws Exception {
    mvc.perform(asHumanAdmin(post(CREDENTIALS + "/" + otherCourseKey + "/discover-models")))
        .andExpect(status().isNotFound());
    mvc.perform(asHumanAdmin(request("top-up", otherCourseKey))).andExpect(status().isNotFound());
  }

  @Test
  void anotherOrganizationsModelAnswersLikeOneThatDoesNotExist() throws Exception {
    JsonNode foreign = body(mvc.perform(asHumanAdmin(delete(MODELS + otherDeployment)))
        .andExpect(status().isNotFound()));
    JsonNode missing = body(mvc.perform(asHumanAdmin(delete(MODELS + UUID.randomUUID())))
        .andExpect(status().isNotFound()));

    assertThat(foreign.path("detail")).isEqualTo(missing.path("detail"));
    assertThat(jdbc.queryForObject("select candidate_archived_at is null from llm.model_deployments where id = ?",
        Boolean.class, otherDeployment)).isTrue();
  }

  @Test
  void anotherOrganizationsModelIsNotProbedForToolCalling() throws Exception {
    JsonNode foreign = body(mvc.perform(asHumanAdmin(post(DEPLOYMENTS + otherDeployment + "/verify-tool-calling")))
        .andExpect(status().isNotFound()));
    JsonNode missing = body(mvc.perform(asHumanAdmin(post(DEPLOYMENTS + UUID.randomUUID() + "/verify-tool-calling")))
        .andExpect(status().isNotFound()));

    assertThat(foreign.path("detail")).isEqualTo(missing.path("detail"));
    assertThat(jdbc.queryForObject("select tool_calls_verified_at is null from llm.model_deployments where id = ?",
        Boolean.class, otherDeployment)).isTrue();
  }

  @Test
  void anotherOrganizationsModelLimitAnswersLikeOneThatDoesNotExist() throws Exception {
    JsonNode foreign = body(mvc.perform(requestLimit(otherDeployment)).andExpect(status().isNotFound()));
    JsonNode missing = body(mvc.perform(requestLimit(UUID.randomUUID())).andExpect(status().isNotFound()));

    assertThat(foreign.path("detail")).isEqualTo(missing.path("detail"));
    assertThat(jdbc.queryForObject("select max_request_tokens from llm.model_deployments where id = ?",
        Integer.class, otherDeployment)).isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"chat", "stream", "activate", "archive", "select", "usage"})
  void anotherOrganizationsEvaluatorCandidateAnswersLikeOneThatDoesNotExist(String operation) throws Exception {
    occupySlot(otherDeployment, CANDIDATE_SLOT);

    JsonNode foreign = body(mvc.perform(asHumanAdmin(evaluator(operation, otherDeployment)))
        .andExpect(status().isNotFound()));
    JsonNode missing = body(mvc.perform(asHumanAdmin(evaluator(operation, UUID.randomUUID())))
        .andExpect(status().isNotFound()));

    assertThat(foreign.path("detail")).isEqualTo(missing.path("detail"));
    assertThat(foreign.path("code")).isEqualTo(missing.path("code"));
    assertThat(jdbc.queryForObject("select candidate_archived_at is null and not calibration_target"
        + " and evaluator_state = 'CANDIDATE' from llm.model_deployments where id = ?",
        Boolean.class, otherDeployment)).isTrue();
  }

  @Test
  void evaluatorScreenListsOnlyTheOrganizationsCandidates() throws Exception {
    occupySlot(otherDeployment, CANDIDATE_SLOT);
    UUID own = ownCandidate();

    var listed = ids(body(mvc.perform(asHumanAdmin(get(EVALUATORS))).andExpect(status().isOk())).path("items"), "id");

    assertThat(listed).contains(own.toString()).doesNotContain(otherDeployment.toString());
  }

  @Test
  void aCourseOnlyOffersCalibrationModelsOfItsOrganization() throws Exception {
    occupySlot(otherDeployment, CANDIDATE_SLOT);
    UUID own = ownCandidate();

    CURSOS_DEL_DOCENTE.add(ownCourse);
    CURSOS_CON_PROFESSOR.add(ownCourse);

    var offered = ids(body(mvc.perform(GatewayHeaders.humanAs(TEACHER, "PROFESSOR")
            .apply(get("/api/llm/courses/" + ownCourse + "/calibration-models")))
        .andExpect(status().isOk())).path("items"), "id");

    assertThat(offered).contains(own.toString()).doesNotContain(otherDeployment.toString());
  }

  @Test
  void theActiveEvaluatorOfAnotherOrganizationIsNotShown() throws Exception {
    occupySlot(otherDeployment, CANDIDATE_SLOT);
    jdbc.update("update llm.model_deployments set evaluator_state = 'CANDIDATE' where evaluator_state = 'ACTIVE'");
    jdbc.update("update llm.model_deployments set evaluator_state = 'ACTIVE' where id = ?", otherDeployment);

    var response = mvc.perform(asHumanAdmin(get(EVALUATORS + "/active"))).andExpect(status().isOk());

    assertThat(response.andReturn().getResponse().getContentAsString()).doesNotContain(otherKey.toString());
  }

  @Test
  void theCalibrationTargetOfAnotherOrganizationIsNotShown() throws Exception {
    occupySlot(otherDeployment, CANDIDATE_SLOT);
    jdbc.update("update llm.model_deployments set calibration_target = false where calibration_target");
    jdbc.update("update llm.model_deployments set calibration_target = true where id = ?", otherDeployment);

    var response = mvc.perform(asHumanAdmin(get(EVALUATORS + "/calibration-target"))).andExpect(status().isOk());

    assertThat(response.andReturn().getResponse().getContentAsString()).doesNotContain(otherKey.toString());
  }

  @Test
  void anOwnEvaluatorCandidateStaysReachable() throws Exception {
    UUID own = ownCandidate();

    mvc.perform(asHumanAdmin(get(EVALUATORS + "/" + own + "/usage"))).andExpect(status().isOk());
    mvc.perform(asHumanAdmin(post(EVALUATORS + "/" + own + "/select-for-calibration"))).andExpect(status().isOk());
    mvc.perform(asHumanAdmin(delete(EVALUATORS + "/" + own))).andExpect(status().isOk());
  }

  // Each organization has its own slots, active evaluator and calibration target: what another
  // one holds is neither archived, replaced nor a reason to refuse.
  @Test
  void bothOrganizationsMayHoldTheSameSlot() throws Exception {
    occupySlot(otherDeployment, CANDIDATE_SLOT);

    mvc.perform(asHumanAdmin(post(CREDENTIALS + "/" + ownKey + "/deployments"))
        .content("{\"model_id\":\"fake-own\",\"slot\":" + CANDIDATE_SLOT + "}"))
        .andExpect(status().is2xxSuccessful());

    assertThat(jdbc.queryForObject("select candidate_slot from llm.model_deployments where id = ?"
        + " and candidate_archived_at is null", Integer.class, otherDeployment)).isEqualTo(CANDIDATE_SLOT);
    assertThat(jdbc.queryForObject("select count(*) from llm.model_deployments where credential_id = ?"
        + " and candidate_slot = ? and candidate_archived_at is null", Integer.class, ownKey, CANDIDATE_SLOT))
        .isOne();
  }

  @Test
  void eachOrganizationHasItsOwnActiveEvaluatorAndCalibrationTarget() throws Exception {
    occupySlot(otherDeployment, CANDIDATE_SLOT);
    jdbc.update("update llm.model_deployments set evaluator_state = 'CANDIDATE', calibration_target = false"
        + " where (evaluator_state = 'ACTIVE' or calibration_target) and organization_id = ?",
        TestOrganization.ID);
    jdbc.update("update llm.model_deployments set evaluator_state = 'ACTIVE', calibration_target = true"
        + " where id = ?", otherDeployment);
    UUID own = ownCandidate();
    jdbc.update("update llm.model_deployments set chat_verified_at = now() where id = ?", own);

    mvc.perform(asHumanAdmin(post(EVALUATORS + "/" + own + "/activate"))).andExpect(status().isOk());
    mvc.perform(asHumanAdmin(post(EVALUATORS + "/" + own + "/select-for-calibration")))
        .andExpect(status().isOk());

    assertThat(jdbc.queryForObject("select evaluator_state = 'ACTIVE' and calibration_target"
        + " from llm.model_deployments where id = ?", Boolean.class, otherDeployment)).isTrue();
    assertThat(jdbc.queryForObject("select evaluator_state = 'ACTIVE' and calibration_target"
        + " from llm.model_deployments where id = ?", Boolean.class, own)).isTrue();
  }

  // A passed calibration promotes through the same activation, from a worker with no organization
  // in context: it replaces only the evaluator of the organization that owns the model.
  @Test
  void aCalibrationPromotionOnlyReplacesTheEvaluatorOfItsOwnOrganization() {
    occupySlot(otherDeployment, CANDIDATE_SLOT);
    jdbc.update("update llm.model_deployments set evaluator_state = 'CANDIDATE', calibration_target = false"
        + " where (evaluator_state = 'ACTIVE' or calibration_target) and organization_id = ?",
        TestOrganization.ID);
    jdbc.update("update llm.model_deployments set evaluator_state = 'ACTIVE' where id = ?", otherDeployment);
    UUID own = ownCandidate();
    jdbc.update("update llm.model_deployments set chat_verified_at = now() where id = ?", own);

    calibrationCredentials.activate(own);

    assertThat(jdbc.queryForObject("select evaluator_state::text from llm.model_deployments where id = ?",
        String.class, otherDeployment)).isEqualTo("ACTIVE");
    assertThat(jdbc.queryForObject("select evaluator_state::text from llm.model_deployments where id = ?",
        String.class, own)).isEqualTo("ACTIVE");
  }

  // The evaluator in use that a course defaults to is resolved inside the request's
  // organization: another organization's ACTIVE model neither hides nor replaces it.
  @Test
  void theDefaultEvaluatorInUseIsResolvedWithinTheRequestOrganization() throws Exception {
    occupySlot(otherDeployment, CANDIDATE_SLOT);
    jdbc.update("update llm.model_deployments set evaluator_state = 'CANDIDATE', calibration_target = false"
        + " where evaluator_state = 'ACTIVE' or calibration_target");
    jdbc.update("update llm.model_deployments set evaluator_state = 'ACTIVE' where id = ?", otherDeployment);
    UUID own = ownCandidate();

    try (var binding = organizationScope.bindOrganization(TestOrganization.ID)) {
      assertThat(providerCredentials.activeCandidate()).isEmpty();

      jdbc.update("update llm.model_deployments set evaluator_state = 'CANDIDATE' where id = ?", otherDeployment);
      jdbc.update("update llm.model_deployments set evaluator_state = 'ACTIVE' where id = ?", own);
      assertThat(providerCredentials.activeCandidate()).hasValueSatisfying(
          found -> assertThat(found.id()).isEqualTo(own));
    }
  }

  // Claims of the same organization still run one at a time under a lock keyed by the organization:
  // a request that arrives while another is taking the slot waits and then takes it.
  @Test
  void aConcurrentClaimOfTheSameSlotWaitsForTheOrganizationsLock() throws Exception {
    var held = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<?> foreign = pool.submit(() -> transactions.executeWithoutResult(status -> {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { },
            "llm:evaluator-slots:" + TestOrganization.ID);
        held.countDown();
        awaitQuietly(release);
      }));
      assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
      Future<?> own = pool.submit(() -> credentials.createCandidate(ownKey, new ModelDescriptor("fake-own",
          "fake-own", null, new ProviderCapabilities(true, true, true, false, false, false, false, false, false),
          Map.of()), CANDIDATE_SLOT));

      Thread.sleep(300);
      assertThat(own.isDone()).isFalse();
      release.countDown();
      foreign.get(10, TimeUnit.SECONDS);

      own.get(10, TimeUnit.SECONDS);
    } finally {
      release.countDown();
      pool.shutdownNow();
    }
    assertThat(jdbc.queryForObject("select count(*) from llm.model_deployments where credential_id = ?"
        + " and candidate_slot = ? and candidate_archived_at is null", Integer.class, ownKey, CANDIDATE_SLOT))
        .isOne();
  }

  private static void awaitQuietly(CountDownLatch latch) {
    try {
      latch.await(10, TimeUnit.SECONDS);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  @Test
  void theCalibrationTargetOfAnotherOrganizationIsNotReplaced() throws Exception {
    occupySlot(otherDeployment, CANDIDATE_SLOT);
    jdbc.update("update llm.model_deployments set calibration_target = false where calibration_target"
        + " and organization_id = ?", TestOrganization.ID);
    jdbc.update("update llm.model_deployments set calibration_target = true where id = ?", otherDeployment);
    UUID own = ownCandidate();

    mvc.perform(asHumanAdmin(post(EVALUATORS + "/" + own + "/select-for-calibration")))
        .andExpect(status().isOk());

    assertThat(jdbc.queryForObject("select calibration_target from llm.model_deployments where id = ?",
        Boolean.class, otherDeployment)).isTrue();
  }

  private static MockHttpServletRequestBuilder evaluator(String operation, UUID id) {
    String candidate = EVALUATORS + "/" + id;
    String message = "{\"message\":\"Intento cruzado\"}";
    return switch (operation) {
      case "chat" -> post(candidate + "/chat").content(message);
      case "stream" -> post(candidate + "/chat/stream").content(message);
      case "activate" -> post(candidate + "/activate");
      case "archive" -> delete(candidate);
      case "select" -> post(candidate + "/select-for-calibration");
      default -> get(candidate + "/usage");
    };
  }

  /** Whoever of the same organization holds the slot is archived first. */
  private void occupySlot(UUID deployment, int slot) {
    jdbc.update("update llm.model_deployments set candidate_archived_at = now(), candidate_slot = null,"
        + " calibration_target = false where candidate_slot = ? and candidate_archived_at is null"
        + " and credential_id in (select c.id from llm.provider_credentials c where c.organization_id ="
        + " (select k.organization_id from llm.provider_credentials k join llm.model_deployments d"
        + " on d.credential_id = k.id where d.id = ?))", slot, deployment);
    jdbc.update("update llm.model_deployments set candidate_slot = ? where id = ?", slot, deployment);
  }

  private UUID ownCandidate() {
    UUID own = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities, evaluator_state) values (?, ?, 'fake', '1', 'fake-own', 'v1',"
        + " '{}'::jsonb, 'CANDIDATE')", own, ownKey);
    deployments.add(own);
    occupySlot(own, CANDIDATE_SLOT - 1);
    return own;
  }

  private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder requestLimit(
      UUID deployment) {
    return asHumanAdmin(put(MODELS + deployment + "/request-limit"))
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
        .content("{\"max_request_tokens\":6500}");
  }

  @Test
  void aCallerWithoutPermissionIsRefusedBeforeAnyOrganizationCheck() throws Exception {
    var teacher = GatewayHeaders.humanAs(TEACHER, "STUDENT").apply(patch(CREDENTIALS + "/" + otherKey))
        .header("X-Organization-Id", TestOrganization.ID.toString())
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
        .content("{\"display_name\":\"Cambiado\"}");

    mvc.perform(teacher).andExpect(status().isForbidden());
  }

  @Test
  void aCallerWithoutOrganizationSeesNothing() throws Exception {
    mvc.perform(withoutOrganization(asHumanAdmin(get(CREDENTIALS)))).andExpect(status().isNotFound());
    mvc.perform(withoutOrganization(asHumanAdmin(get(KEY_FUNDS)))).andExpect(status().isNotFound());
    // The spend queries require an organization; only these routes reach them and they stop first.
    mvc.perform(withoutOrganization(asHumanAdmin(get("/api/llm/admin/consumption/providers"))))
        .andExpect(status().isNotFound());
    mvc.perform(withoutOrganization(asHumanAdmin(request("discover", ownKey)))).andExpect(status().isNotFound());
    mvc.perform(withoutOrganization(asHumanAdmin(get(EVALUATORS)))).andExpect(status().isNotFound());
  }

  @Test
  void aTeacherWithoutOrganizationIsStoppedBeforeReachingTheirPersonalKeys() throws Exception {
    personalKey();

    JsonNode problem = body(mvc.perform(withoutOrganization(GatewayHeaders.humanAs(TEACHER, "PROFESSOR")
            .apply(get(MY_KEY_SPEND))))
        .andExpect(status().isNotFound()));

    assertThat(problem.has("items")).isFalse();
  }

  @Test
  void aPersonalKeyShowsWhatItSpentInAnotherOrganizationsCourse() throws Exception {
    UUID personal = personalKey();
    call(otherCourse, otherOrganization, personal, "3.00");

    var items = body(mvc.perform(GatewayHeaders.humanAs(TEACHER, "PROFESSOR").apply(get(MY_KEY_SPEND)))
        .andExpect(status().isOk())).path("items");

    // Other ITs leave personal keys of the same teacher behind: look only at the one created here.
    var own = new java.util.ArrayList<JsonNode>();
    items.forEach(item -> {
      if (personal.toString().equals(item.path("credential_id").asText())) {
        own.add(item);
      }
    });
    assertThat(own).singleElement().satisfies(item -> {
      assertThat(item.path("credential_id").asText()).isEqualTo(personal.toString());
      assertThat(new BigDecimal(item.path("period_spent_usd").asText())).isGreaterThanOrEqualTo(new BigDecimal("3"));
    });
  }

  private UUID personalKey() {
    UUID personal = UUID.randomUUID();
    jdbc.update(
        "insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
            + " secret_mask, created_by_user_id, state, scope, secret_source, secret_ref, secret_version,"
            + " owner_user_id, organization_id) values (?, 'fake', ?, '{}'::jsonb, 'No necesita clave', ?, 'ACTIVE',"
            + " 'USER'::llm.provider_credential_scope, 'VAULT', ?, 1, ?, ?)",
        personal, "Personal " + personal, TEACHER, "tpi/g03/llm-providers/it/" + personal, TEACHER,
        UUID.fromString("a0000000-0000-4000-8000-000000000001"));
    keys.add(personal);
    return personal;
  }

  @Test
  void aGlobalKeyCannotBeCreatedWithoutOrganization() throws Exception {
    String name = "Sin organizacion " + UUID.randomUUID();
    mvc.perform(withoutOrganization(asHumanAdmin(post(CREDENTIALS).content(newKey(name)))))
        .andExpect(status().isNotFound());

    assertThat(jdbc.queryForObject("select count(*) from llm.provider_credentials where display_name = ?",
        Integer.class, name)).isZero();
  }

  @Test
  void ownKeyStaysReachable() throws Exception {
    mvc.perform(asHumanAdmin(post(KEY_FUNDS + "/" + ownKey + "/funds/top-ups")
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content("{\"amount_usd\":\"10\",\"reason\":\"Carga propia\"}")))
        .andExpect(status().isCreated());

    assertThat(jdbc.queryForObject("select count(*) from llm.ai_provider_funds where credential_id = ?",
        Integer.class, ownKey)).isOne();
  }

  @Test
  void newKeyBelongsToTheCallersOrganization() throws Exception {
    UUID created = create("Nueva " + UUID.randomUUID());

    assertThat(jdbc.queryForObject("select organization_id from llm.provider_credentials where id = ?",
        UUID.class, created)).isEqualTo(TestOrganization.ID);
  }

  @Test
  void aNameIsUniquePerOrganization() throws Exception {
    String takenByOther = "Otra " + otherKey;

    UUID created = create(takenByOther);

    assertThat(created).isNotEqualTo(otherKey);
    mvc.perform(asHumanAdmin(post(CREDENTIALS).content(newKey(takenByOther)))).andExpect(status().isConflict());
  }

  private UUID create(String name) throws Exception {
    UUID created = UUID.fromString(body(mvc.perform(asHumanAdmin(post(CREDENTIALS).content(newKey(name))))
        .andExpect(status().isOk())).path("id").asText());
    keys.add(created);
    return created;
  }

  private static String newKey(String name) {
    return "{\"provider_key\":\"fake\",\"display_name\":\"" + name + "\"}";
  }

  private static MockHttpServletRequestBuilder request(String operation, UUID id) {
    String key = CREDENTIALS + "/" + id;
    String funds = KEY_FUNDS + "/" + id + "/funds";
    String amount = "{\"amount_usd\":\"10\",\"reason\":\"Intento cruzado\"}";
    String model = "{\"model_id\":\"fake-x\"}";
    return switch (operation) {
      case "edit" -> patch(key).content("{\"display_name\":\"Cambiado\"}");
      case "rotate" -> put(key + "/secret").content("{\"secrets\":{\"apiKey\":\"sk-x\"}}");
      case "remove" -> delete(key);
      case "test" -> post(key + "/connection-test");
      case "models" -> post(key + "/models").content(model);
      case "discover" -> post(key + "/discover-models");
      case "test-model" -> post(key + "/test-model").content(model);
      case "deployments" -> post(key + "/deployments").content("{\"model_id\":\"fake-x\",\"slot\":1}");
      case "funds" -> put(funds).header("Idempotency-Key", UUID.randomUUID().toString()).content(amount);
      default -> post(funds + "/top-ups").header("Idempotency-Key", UUID.randomUUID().toString()).content(amount);
    };
  }

  // Blank, not absent: the test gateway fills an absent header with the default organization.
  private static MockHttpServletRequestBuilder withoutOrganization(MockHttpServletRequestBuilder request) {
    return request.with(built -> {
      built.removeHeader("X-Organization-Id");
      built.addHeader("X-Organization-Id", "");
      return built;
    });
  }

  private UUID key(String scope, UUID course, UUID organization) {
    UUID id = UUID.randomUUID();
    String name = TestOrganization.ID.equals(organization) ? "Propia " + id : "Otra " + id;
    jdbc.update(
        "insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
            + " secret_mask, created_by_user_id, state, scope, secret_source, secret_ref, secret_version,"
            + " course_cohort_id, organization_id) values (?, 'fake', ?, '{}'::jsonb, 'No necesita clave', ?,"
            + " 'ACTIVE', ?::llm.provider_credential_scope, 'VAULT', ?, 1, ?, ?)",
        id, name, TEACHER, scope, "tpi/g03/llm-providers/it/" + id, course, organization);
    keys.add(id);
    return id;
  }

  private void call(UUID course, UUID organization, UUID credential, String cost) {
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, organization_id, function_key, provider, model, domain,"
            + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd, latency_ms, outcome,"
            + " attempts, credential_id) values (?, ?, 'TUTOR', ?, 'm1', 'tutor', ?, true, 10, 10, ?, 1, 'OK', 1, ?)",
        Timestamp.from(Instant.now()), organization, PROVIDER, course, new BigDecimal(cost), credential);
  }

  private static List<String> ids(JsonNode items, String field) {
    return StreamSupport.stream(items.spliterator(), false).map(item -> item.path(field).asText()).toList();
  }
}
