package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures;
import ar.edu.utn.frc.tup.piv.llm.application.service.platform.PlatformAiProperties;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/** La plantilla institucional que arma el admin y la oferta que ven los cursos, contra Postgres real. */
@TestPropertySource(properties = {
    "llm.evaluation.detailed-prompt.enabled=true",
    "llm.evaluation.detailed-prompt.poll-delay-ms=3600000"})
class InstitutionalRubricAuthoringIT extends AbstractIntegrationIT {
  private static final String ADMIN = "/api/llm/admin/rubric-authoring";
  private static final String TEMPLATES = "/api/llm/admin/rubric-templates";
  private static final String DIMS = """
      [{"key":"autonomia","name":"Autonomía","weight":60,"description":"Razona y prueba antes de pedir ayuda"},
       {"key":"claridad","name":"Claridad","weight":40,"description":"Explica su duda con claridad y contexto"}]""";
  private static final String PROMPT = "Evaluá si el alumno razona antes de pedir código, si prueba ideas propias"
      + " y si explica su duda con claridad.";

  @Autowired PlatformAiProperties platformAi;
  @Autowired AuthoringJobRunner runner;
  @Autowired CalibrationRunRepository calibrationRuns;

  @BeforeEach
  void certifiedCandidate() {
    certifiedCandidateOf(UUID.fromString("a0000000-0000-4000-8000-000000000001"));
  }

  /** Cada organización califica con su propio modelo candidato. */
  private void certifiedCandidateOf(UUID organization) {
    var encrypted = crypto.encrypt("{}");
    UUID credentialId = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key, display_name, public_configuration,"
            + " encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state)"
            + " values (?, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?, 'ACTIVE')",
        organization, credentialId, "institutional-" + credentialId, encrypted.value(), encrypted.nonce(), TEACHER);
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target"
        + " and credential_id in (select id from llm.provider_credentials where organization_id = ?)", organization);
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities, evaluator_state, calibration_target) values (?, ?, 'fake', '1', ?,"
            + " 'provider-managed', cast(? as jsonb), 'CANDIDATE', true)",
        UUID.randomUUID(), credentialId, "institutional-model-" + credentialId,
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}");
  }

  @AfterEach
  void restoreDefaults() {
    platformAi.setEnabled(false);
    platformAi.setMonthlyJobLimit(50);
  }

  private static String manual(String name, UUID base, ObjectNode bundle) {
    ObjectNode body = BundleFixtures.MAPPER.createObjectNode().put("origin", "MANUAL");
    if (name != null) {
      body.put("rubric_name", name);
    }
    if (base != null) {
      body.put("base_rubric_version_id", base.toString());
    }
    body.set("bundle", bundle);
    return body.toString();
  }

  private static String newCases(String name, int count) {
    ObjectNode body = BundleFixtures.MAPPER.createObjectNode().put("origin", "MANUAL").put("name", name);
    body.set("golden_cases", BundleFixtures.bundle(count).get("golden_cases"));
    return body.toString();
  }

  /** Bundle de una sola dimensión: la plantilla institucional admite 1..N. */
  private static ObjectNode singleDimension() {
    ObjectNode bundle = BundleFixtures.bundle(3);
    ArrayNode dimensions = BundleFixtures.MAPPER.createArrayNode();
    dimensions.add(BundleFixtures.dimension("autonomia", "Autonomía", 100));
    bundle.set("dimensions", dimensions);
    bundle.path("golden_cases").forEach(c -> {
      ((ObjectNode) c.path("reference_scores")).remove("claridad");
      ((ObjectNode) c.path("score_justifications")).remove("claridad");
    });
    return bundle;
  }

  private ResultActions confirm(String key, String content) throws Exception {
    var request = asHumanAdmin(post(ADMIN + "/confirmations")).content(content);
    return mvc.perform(key == null ? request : request.header("Idempotency-Key", key));
  }

  private JsonNode publish(String name) throws Exception {
    return body(confirm(UUID.randomUUID().toString(), manual(name, null, BundleFixtures.bundle(3)))
        .andExpect(status().isCreated()));
  }

  /** Publica una plantilla y deja su corrida aprobada, así pasa a ser el perfil vigente. */
  private UUID publishAsProfile(String name) throws Exception {
    var created = publish(name);
    finish(created.path("calibration_run_id").asText(), true);
    return UUID.fromString(created.path("rubric_version_id").asText());
  }

  private static String unique(String base) {
    return base + " " + UUID.randomUUID();
  }

  /** Cierra la corrida como lo hace el worker: pasa de RUNNING a PASSED o FAILED. */
  private void finish(String run, boolean pass) {
    jdbc.update("update llm.calibration_runs set state = 'RUNNING' where id = ?::uuid", run);
    calibrationRuns.finish(UUID.fromString(run), pass, BigDecimal.ZERO, 0);
  }

  private String profileRubric() throws Exception {
    return body(mvc.perform(asHumanAdmin(get("/api/llm/admin/institutional-calibration/profile")))
        .andExpect(status().isOk())).path("rubric_version_id").asText();
  }

  private int count(String sql, Object... args) {
    Integer total = jdbc.queryForObject(sql, Integer.class, args);
    return total == null ? 0 : total;
  }

  @Test
  void theAdminPublishesAnInstitutionalTemplateWithAQueuedRunAndItBecomesTheProfileOnlyWhenTheRunPasses() throws Exception {
    String name = unique("Institucional");
    var created = body(confirm(UUID.randomUUID().toString(), manual(name, null, BundleFixtures.bundle(3)))
        .andExpect(status().isCreated()));

    UUID rubric = UUID.fromString(created.path("rubric_version_id").asText());
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());
    UUID run = UUID.fromString(created.path("calibration_run_id").asText());
    assertThat(jdbc.queryForMap("select v.rubric_kind::text as kind, v.state::text as state, f.scope::text as scope,"
        + " f.course_id from llm.rubric_version_v2 v join llm.rubric_families f on f.id = v.family_id"
        + " where v.id = ?", rubric))
        .containsEntry("kind", "MODULAR_CUSTOM").containsEntry("state", "PUBLISHED")
        .containsEntry("scope", "PLATFORM").containsEntry("course_id", null);
    assertThat(count("select count(*) from llm.rubric_custom_dimensions where rubric_version_id = ?", rubric))
        .isEqualTo(2);
    assertThat(jdbc.queryForObject("select prepared_for_rubric_version_id from llm.golden_set_versions where id = ?",
        UUID.class, golden)).isEqualTo(rubric);
    assertThat(jdbc.queryForObject("select golden_set_version_id from llm.calibration_runs where id = ?",
        UUID.class, run)).isEqualTo(golden);
    assertThat(count("select count(*) from llm.institutional_calibration_profiles where rubric_version_id = ?",
        rubric)).isZero();

    finish(run.toString(), true);

    assertThat(profileRubric()).isEqualTo(rubric.toString());
    assertThat(jdbc.queryForObject("select golden_set_version_id from llm.institutional_calibration_profiles",
        UUID.class)).isEqualTo(golden);
  }

  @Test
  void aFailedRunLeavesTheCurrentProfileAndAnOlderRunCannotOverwriteANewerOne() throws Exception {
    var first = publish(unique("Vigente"));
    finish(first.path("calibration_run_id").asText(), true);
    String current = profileRubric();
    assertThat(current).isEqualTo(first.path("rubric_version_id").asText());

    var failing = publish(unique("Fallida"));
    finish(failing.path("calibration_run_id").asText(), false);
    assertThat(profileRubric()).isEqualTo(current);

    var older = publish(unique("Vieja"));
    var newer = publish(unique("Nueva"));
    finish(older.path("calibration_run_id").asText(), true);
    assertThat(profileRubric()).isEqualTo(current);
    finish(newer.path("calibration_run_id").asText(), true);
    assertThat(profileRubric()).isEqualTo(newer.path("rubric_version_id").asText());
  }

  @Test
  void anOlderPassedRunBecomesTheProfileWhenTheNewerOneFails() throws Exception {
    var base = publish(unique("Base"));
    finish(base.path("calibration_run_id").asText(), true);
    var older = publish(unique("Aprobada"));
    var newer = publish(unique("Fallida despues"));

    finish(older.path("calibration_run_id").asText(), true);
    assertThat(profileRubric()).isEqualTo(base.path("rubric_version_id").asText());
    finish(newer.path("calibration_run_id").asText(), false);

    assertThat(profileRubric()).isEqualTo(older.path("rubric_version_id").asText());
  }

  @Test
  void aTemplateWhoseFirstRunFailedCanStillReceiveCases() throws Exception {
    var base = publish(unique("Vigente"));
    finish(base.path("calibration_run_id").asText(), true);
    var failed = publish(unique("Primera corrida fallida"));
    finish(failed.path("calibration_run_id").asText(), false);
    assertThat(profileRubric()).isEqualTo(base.path("rubric_version_id").asText());

    var created = body(mvc.perform(asHumanAdmin(post(TEMPLATES + "/" + failed.path("rubric_version_id").asText()
        + "/golden-set-confirmations")).header("Idempotency-Key", UUID.randomUUID().toString())
        .content(newCases(unique("Mas casos"), 3))).andExpect(status().isCreated()));

    assertThat(created.path("calibration_run_id").asText()).isNotBlank();
    assertThat(profileRubric()).isEqualTo(base.path("rubric_version_id").asText());
  }

  @Test
  void aTemplateCanHaveASingleDimension() throws Exception {
    var created = body(confirm(UUID.randomUUID().toString(), manual(unique("Una sola"), null, singleDimension()))
        .andExpect(status().isCreated()));

    assertThat(count("select count(*) from llm.rubric_custom_dimensions where rubric_version_id = ?",
        UUID.fromString(created.path("rubric_version_id").asText()))).isEqualTo(1);
  }

  @Test
  void theSameKeyRepeatsTheResultOnlyForTheSameTemplate() throws Exception {
    String key = UUID.randomUUID().toString();
    String content = manual(unique("Repetible"), null, BundleFixtures.bundle(3));
    var first = body(confirm(key, content).andExpect(status().isCreated()));

    var again = body(confirm(key, content).andExpect(status().isCreated()));

    assertThat(again.path("rubric_version_id").asText()).isEqualTo(first.path("rubric_version_id").asText());
    assertThat(again.path("calibration_run_id").asText()).isEqualTo(first.path("calibration_run_id").asText());
    var reused = body(confirm(key, manual(unique("Otra"), null, singleDimension()))
        .andExpect(status().isConflict()));
    assertThat(reused.path("code").asText()).isEqualTo("LLM_IDEMPOTENCY_KEY_REUSED");
  }

  @Test
  void theSameKeyWithOtherContentIs409AndKeepsTheFirstRunWithItsFingerprint() throws Exception {
    String key = UUID.randomUUID().toString();
    String name = unique("Huella");
    var first = body(confirm(key, manual(name, null, BundleFixtures.bundle(3))).andExpect(status().isCreated()));

    var reused = body(confirm(key, manual(name, null, BundleFixtures.bundle(4))).andExpect(status().isConflict()));

    assertThat(reused.path("code").asText()).isEqualTo("LLM_IDEMPOTENCY_KEY_REUSED");
    assertThat(count("select count(*) from llm.calibration_runs where idempotency_key = cast(? as uuid)"
        + " and request_hash is not null", key)).isEqualTo(1);
    var again = body(confirm(key, manual(name, null, BundleFixtures.bundle(3))).andExpect(status().isCreated()));
    assertThat(again.path("calibration_run_id").asText()).isEqualTo(first.path("calibration_run_id").asText());
  }

  @Test
  void aRepeatedNameIs409_aMissingKeyIs422_andAnInvalidBundleIs422() throws Exception {
    String name = unique("Nombre");
    publish(name);

    var taken = body(confirm(UUID.randomUUID().toString(), manual(name, null, BundleFixtures.bundle(3)))
        .andExpect(status().isConflict()));
    assertThat(taken.path("code").asText()).isEqualTo("LLM_RUBRIC_NAME_TAKEN");
    confirm(null, manual(unique("Sin clave"), null, BundleFixtures.bundle(3)))
        .andExpect(status().isUnprocessableEntity());
    ObjectNode invalid = BundleFixtures.bundle(3);
    ((ObjectNode) invalid.path("golden_cases").get(0).path("reference_scores")).remove("claridad");
    var rejected = body(confirm(UUID.randomUUID().toString(), manual(unique("Inválida"), null, invalid))
        .andExpect(status().isUnprocessableEntity()));
    assertThat(rejected.path("code").asText()).isEqualTo("RUBRIC_BUNDLE_INVALID");
  }

  @Test
  void aBaseVersionSavesTheNextVersionOfItsFamily() throws Exception {
    String name = unique("Familia");
    UUID base = UUID.fromString(publish(name).path("rubric_version_id").asText());

    var next = body(confirm(UUID.randomUUID().toString(), manual(null, base, BundleFixtures.bundle(3)))
        .andExpect(status().isCreated()));

    UUID rubric = UUID.fromString(next.path("rubric_version_id").asText());
    assertThat(jdbc.queryForMap("select v.version_no, v.based_on_version_id, f.name from llm.rubric_version_v2 v"
        + " join llm.rubric_families f on f.id = v.family_id where v.id = ?", rubric))
        .containsEntry("version_no", 2).containsEntry("based_on_version_id", base).containsEntry("name", name);
    assertThat(jdbc.queryForObject("select f.name from llm.golden_set_versions v join llm.golden_set_families f"
        + " on f.id = v.family_id where v.id = ?", String.class,
        UUID.fromString(next.path("golden_set_version_id").asText()))).isEqualTo(name + " · v2");
    confirm(UUID.randomUUID().toString(), manual("Otro nombre", base, BundleFixtures.bundle(3)))
        .andExpect(status().isUnprocessableEntity());
    confirm(UUID.randomUUID().toString(), manual(null, UUID.randomUUID(), BundleFixtures.bundle(3)))
        .andExpect(status().isConflict());
  }

  @Test
  void aNextVersionSkipsNumbersAlreadyTakenWhenTheFamilyCounterIsStale() throws Exception {
    UUID base = UUID.fromString(publish(unique("Contador")).path("rubric_version_id").asText());
    // Production rows can carry a counter behind the versions that exist: the legacy
    // next-version editor created version 2 without advancing next_version.
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, name, created_by_user_id)"
            + " select ?, family_id, 2, name, created_by_user_id from llm.rubric_version_v2 where id = ?",
        UUID.randomUUID(), base);
    assertThat(jdbc.queryForObject("select f.next_version from llm.rubric_families f"
        + " join llm.rubric_version_v2 v on v.family_id = f.id where v.id = ?", Integer.class, base))
        .isEqualTo(2);

    var next = body(confirm(UUID.randomUUID().toString(), manual(null, base, BundleFixtures.bundle(3)))
        .andExpect(status().isCreated()));

    UUID created = UUID.fromString(next.path("rubric_version_id").asText());
    assertThat(jdbc.queryForObject("select version_no from llm.rubric_version_v2 where id = ?",
        Integer.class, created)).isEqualTo(3);
  }

  @Test
  void theLegacyNextVersionEditorAdvancesTheFamilyCounter() throws Exception {
    UUID base = UUID.fromString(publish(unique("Siguiente")).path("rubric_version_id").asText());

    var created = body(mvc.perform(asHumanAdmin(post(TEMPLATES + "/" + base + "/next-version")))
        .andExpect(status().isCreated()));

    assertThat(jdbc.queryForObject("select f.next_version from llm.rubric_families f"
        + " join llm.rubric_version_v2 v on v.family_id = f.id where v.id = ?", Integer.class,
        UUID.fromString(created.path("id").asText()))).isEqualTo(3);
  }

  @Test
  void newCasesRecalibrateOnlyTheTemplateOfTheCurrentProfile() throws Exception {
    UUID first = UUID.fromString(publish(unique("Vieja")).path("rubric_version_id").asText());
    var second = body(confirm(UUID.randomUUID().toString(), manual(null, first, BundleFixtures.bundle(3)))
        .andExpect(status().isCreated()));
    UUID current = UUID.fromString(second.path("rubric_version_id").asText());
    finish(second.path("calibration_run_id").asText(), true);

    var stale = body(mvc.perform(asHumanAdmin(post(TEMPLATES + "/" + first + "/golden-set-confirmations"))
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(newCases(unique("Casos"), 3)))
        .andExpect(status().isConflict()));
    assertThat(stale.path("code").asText()).isEqualTo("LLM_INSTITUTIONAL_OFFER_STALE");
    assertThat(body(mvc.perform(asHumanAdmin(get("/api/llm/admin/institutional-calibration/profile")))
        .andExpect(status().isOk())).path("rubric_version_id").asText()).isEqualTo(current.toString());

    String name = unique("Casos");
    var created = body(mvc.perform(asHumanAdmin(post(TEMPLATES + "/" + current + "/golden-set-confirmations"))
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(newCases(name, 4)))
        .andExpect(status().isCreated()));
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());
    assertThat(count("select count(*) from llm.golden_set_cases where golden_set_version_id = ?", golden))
        .isEqualTo(4);
    assertThat(jdbc.queryForObject("select prepared_for_rubric_version_id from llm.golden_set_versions where id = ?",
        UUID.class, golden)).isEqualTo(current);
    mvc.perform(asHumanAdmin(post(TEMPLATES + "/" + current + "/golden-set-confirmations"))
        .content(newCases(unique("Sin clave"), 3))).andExpect(status().isUnprocessableEntity());
  }

  @Test
  void onlyAnAdminReachesTheInstitutionalRoutes() throws Exception {
    UUID course = UUID.randomUUID();

    mvc.perform(asHumanTeacher(post(ADMIN + "/confirmations"), course).header("Idempotency-Key",
        UUID.randomUUID().toString()).content(manual(unique("Docente"), null, BundleFixtures.bundle(3))))
        .andExpect(status().isForbidden());
    mvc.perform(asHumanTeacher(post(ADMIN + "/prompt-previews"), course).content("{}"))
        .andExpect(status().isForbidden());
    mvc.perform(asHumanTeacher(get(ADMIN + "/lock"), course)).andExpect(status().isForbidden());
  }

  @Test
  void theNonAiStepsWorkWithoutThePlatformAiFlag() throws Exception {
    var preview = body(mvc.perform(asHumanAdmin(post(ADMIN + "/prompt-previews"))
        .content("{\"dimensions\":" + DIMS + ",\"case_count\":3}")).andExpect(status().isOk()));
    assertThat(preview.path("case_count").asInt()).isEqualTo(3);
    assertThat(preview.path("user_prompt").asText()).isNotBlank();
    var template = body(mvc.perform(asHumanAdmin(post(ADMIN + "/external-templates"))
        .content("{\"dimensions\":" + DIMS + ",\"user_prompt\":\"" + PROMPT + "\",\"case_count\":3}"))
        .andExpect(status().isOk()));
    assertThat(template.path("instructions_text").asText()).isNotBlank();
    var invalid = body(mvc.perform(asHumanAdmin(post(ADMIN + "/external-validations"))
        .content("{\"dimensions\":" + DIMS + ",\"pasted_text\":\"no es json\"}")).andExpect(status().isOk()));
    assertThat(invalid.path("valid").asBoolean()).isFalse();
    assertThat(invalid.path("errors")).isNotEmpty();
    mvc.perform(asHumanAdmin(post(ADMIN + "/prompt-previews"))
        .content("{\"dimensions\":" + DIMS + ",\"case_count\":99}")).andExpect(status().isUnprocessableEntity());
    mvc.perform(asHumanAdmin(post(ADMIN + "/external-templates"))
        .content("{\"dimensions\":" + DIMS + ",\"user_prompt\":\"\",\"case_count\":3}"))
        .andExpect(status().is4xxClientError());
    assertThat(body(mvc.perform(asHumanAdmin(get(ADMIN + "/lock"))).andExpect(status().isOk())).path("blocked")
        .asBoolean()).isFalse();
  }

  private void drain() {
    while (runner.runNext()) {
      // Corre lo encolado por este y otros tests del mismo contexto.
    }
  }

  private String assistBody(boolean withPreflight) {
    return assistBody(PROMPT, withPreflight ? UUID.randomUUID() : null);
  }

  private String assistBody(String prompt, UUID preflightId) {
    ObjectNode node = json.createObjectNode().put("user_prompt", prompt);
    try {
      node.set("dimensions", json.readTree(DIMS));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    if (preflightId != null) {
      node.put("preflight_id", preflightId.toString());
    }
    return node.toString();
  }

  @Test
  void aiRequestsAreRefusedWhileThePlatformAiFlagIsOff() throws Exception {
    mvc.perform(asHumanAdmin(post(ADMIN + "/preflights")).content(assistBody(false)))
        .andExpect(status().isConflict());
    mvc.perform(asHumanAdmin(post(ADMIN + "/proposals")).content(assistBody(true)))
        .andExpect(status().isConflict());
    mvc.perform(asHumanAdmin(post(ADMIN + "/proposals")).content(assistBody(false)))
        .andExpect(status().isUnprocessableEntity());
  }

  @Test
  void preflightProposalAndConfirmationGoEndToEnd_underThePlatformBudget() throws Exception {
    platformAi.setEnabled(true);
    seedFakeFunctionAssignment("generator", FakeProviderAdapter.EVALUATOR_AUTHORING_MODEL_ID);

    var queued = body(mvc.perform(asHumanAdmin(post(ADMIN + "/preflights")).content(assistBody(false)))
        .andExpect(status().isAccepted()));
    String preflightId = queued.path("id").asText();
    assertThat(queued.path("status").asText()).isEqualTo("QUEUED");
    mvc.perform(asHumanAdmin(get(ADMIN + "/preflights/" + UUID.randomUUID()))).andExpect(status().isNotFound());
    mvc.perform(asHumanAdmin(get(ADMIN + "/proposals/" + preflightId))).andExpect(status().isNotFound());
    drain();
    var preflight = body(mvc.perform(asHumanAdmin(get(ADMIN + "/preflights/" + preflightId)))
        .andExpect(status().isOk()));
    assertThat(preflight.path("status").asText()).isEqualTo("COMPLETED");
    assertThat(preflight.path("result").path("sufficient").asBoolean()).isTrue();

    mvc.perform(asHumanAdmin(post(ADMIN + "/proposals"))
        .content(assistBody(PROMPT + " Otro pedido.", UUID.fromString(preflightId))))
        .andExpect(status().isConflict());
    var proposalQueued = body(mvc.perform(asHumanAdmin(post(ADMIN + "/proposals"))
        .content(assistBody(PROMPT, UUID.fromString(preflightId)))).andExpect(status().isAccepted()));
    drain();
    var proposal = body(mvc.perform(asHumanAdmin(get(ADMIN + "/proposals/" + proposalQueued.path("id").asText())))
        .andExpect(status().isOk()));
    assertThat(proposal.path("status").asText()).isEqualTo("COMPLETED");
    JsonNode bundle = proposal.path("result");
    assertThat(bundle.path("provenance").path("origin").asText()).isEqualTo("AI_ASSISTED");

    ObjectNode confirmation = json.createObjectNode();
    confirmation.put("origin", "AI_ASSISTED").put("rubric_name", unique("Asistida")).put("user_prompt", PROMPT);
    confirmation.set("bundle", bundle);
    confirm(UUID.randomUUID().toString(), confirmation.toString()).andExpect(status().isCreated());

    platformAi.setMonthlyJobLimit(count("select count(*) from llm.evaluator_authoring_jobs where course_cohort_id = ?"
        + " and created_at >= date_trunc('month', now())", new UUID(0L, 0L)));
    var exhausted = body(mvc.perform(asHumanAdmin(post(ADMIN + "/preflights")).content(assistBody(false)))
        .andExpect(status().isTooManyRequests()));
    assertThat(exhausted.path("code").asText()).isEqualTo("LLM_PLATFORM_BUDGET_EXCEEDED");
  }

  @Test
  void repeatingAKeyDoesNotSpendBudgetWhileANewKeyIsCutOffAtTheLimit() throws Exception {
    platformAi.setEnabled(true);
    seedFakeFunctionAssignment("generator", FakeProviderAdapter.EVALUATOR_AUTHORING_MODEL_ID);
    String key = UUID.randomUUID().toString();
    var first = body(mvc.perform(asHumanAdmin(post(ADMIN + "/preflights")).header("Idempotency-Key", key)
        .content(assistBody(false))).andExpect(status().isAccepted()));
    platformAi.setMonthlyJobLimit(count("select count(*) from llm.evaluator_authoring_jobs where course_cohort_id = ?"
        + " and created_at >= date_trunc('month', now())", new UUID(0L, 0L)));

    var again = body(mvc.perform(asHumanAdmin(post(ADMIN + "/preflights")).header("Idempotency-Key", key)
        .content(assistBody(false))).andExpect(status().isAccepted()));

    assertThat(again.path("id").asText()).isEqualTo(first.path("id").asText());
    mvc.perform(asHumanAdmin(post(ADMIN + "/preflights")).header("Idempotency-Key", UUID.randomUUID().toString())
        .content(assistBody(false))).andExpect(status().isTooManyRequests());
  }

  @Test
  void withoutACandidateModelTheConfirmationIs409AndCreatesNothing() throws Exception {
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
    int before = count("select count(*) from llm.rubric_families where scope = 'PLATFORM'");
    try {
      var rejected = body(confirm(UUID.randomUUID().toString(), manual(unique("Sin candidato"), null,
          BundleFixtures.bundle(3))).andExpect(status().is4xxClientError()));

      assertThat(rejected.path("code").asText()).isEqualTo("LLM_CALIBRATION_TARGET_NOT_SELECTED");
      assertThat(count("select count(*) from llm.rubric_families where scope = 'PLATFORM'")).isEqualTo(before);
    } finally {
      certifiedCandidate();
    }
  }

  @Test
  void anAssistRequestWithAnInvalidPromptOrCaseCountIs422() throws Exception {
    platformAi.setEnabled(true);

    mvc.perform(asHumanAdmin(post(ADMIN + "/preflights")).content(assistBody("corto", null)))
        .andExpect(status().isUnprocessableEntity());
    mvc.perform(asHumanAdmin(post(ADMIN + "/preflights")).content(
        assistBody(PROMPT, null).replace("}", ",\"case_count\":99}"))).andExpect(status().isUnprocessableEntity());
  }

  @Test
  void invalidNewCasesAre422AndCreateNothing() throws Exception {
    UUID rubric = publishAsProfile(unique("Casos inválidos"));
    ObjectNode invalid = (ObjectNode) json.readTree(newCases(unique("Inválidos"), 3));
    ((ObjectNode) invalid.path("golden_cases").get(0).path("reference_scores")).remove("claridad");
    int before = count("select count(*) from llm.golden_set_families where scope = 'PLATFORM'");

    var rejected = body(mvc.perform(asHumanAdmin(post(TEMPLATES + "/" + rubric + "/golden-set-confirmations"))
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(invalid.toString()))
        .andExpect(status().isUnprocessableEntity()));

    assertThat(rejected.path("code").asText()).isEqualTo("RUBRIC_BUNDLE_INVALID");
    assertThat(count("select count(*) from llm.golden_set_families where scope = 'PLATFORM'")).isEqualTo(before);
  }

  @Test
  void aCourseSeesTheOfferAndItsTeacherAcceptsOrRejectsTheCurrentTemplate() throws Exception {
    var created = publish(unique("Oferta"));
    UUID rubric = UUID.fromString(created.path("rubric_version_id").asText());
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/institutional-calibration";

    var notYet = body(mvc.perform(asHumanTeacher(get(base + "/offer"), course)).andExpect(status().isOk()));
    assertThat(notYet.path("rubric_version_id").asText()).isNotEqualTo(rubric.toString());
    finish(created.path("calibration_run_id").asText(), true);

    var pending = body(mvc.perform(asHumanTeacher(get(base + "/offer"), course)).andExpect(status().isOk()));
    assertThat(pending.path("status").asText()).isEqualTo("PENDING");
    assertThat(pending.path("rubric_version_id").asText()).isEqualTo(rubric.toString());

    var accepted = body(mvc.perform(asHumanTeacher(put(base + "/decision"), course)
        .content("{\"decision\":\"ACCEPTED\",\"rubric_version_id\":\"" + rubric + "\"}"))
        .andExpect(status().isOk()));
    assertThat(accepted.path("status").asText()).isEqualTo("ACCEPTED");
    assertThat(accepted.path("decided_at").asText()).isNotBlank();
    var rejected = body(mvc.perform(asHumanTeacher(put(base + "/decision"), course)
        .content("{\"decision\":\"REJECTED\",\"rubric_version_id\":\"" + rubric + "\"}"))
        .andExpect(status().isOk()));
    assertThat(rejected.path("status").asText()).isEqualTo("REJECTED");
    assertThat(count("select count(*) from llm.course_institutional_adoption where course_id = ?", course))
        .isEqualTo(1);
  }

  @Test
  void aDecisionNeedsAValidAnswerTheCurrentTemplateAndTheCoursesTeacher() throws Exception {
    UUID rubric = publishAsProfile(unique("Decisión"));
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/institutional-calibration";

    mvc.perform(asHumanTeacher(put(base + "/decision"), course)
        .content("{\"decision\":\"TAL_VEZ\",\"rubric_version_id\":\"" + rubric + "\"}"))
        .andExpect(status().isUnprocessableEntity());
    mvc.perform(asHumanTeacher(put(base + "/decision"), course).content("{\"decision\":\"ACCEPTED\"}"))
        .andExpect(status().isUnprocessableEntity());
    var stale = body(mvc.perform(asHumanTeacher(put(base + "/decision"), course)
        .content("{\"decision\":\"ACCEPTED\",\"rubric_version_id\":\"" + UUID.randomUUID() + "\"}"))
        .andExpect(status().isConflict()));
    assertThat(stale.path("code").asText()).isEqualTo("LLM_INSTITUTIONAL_OFFER_STALE");
    mvc.perform(asHumanTeacher(get(base + "/offer"), UUID.randomUUID())).andExpect(status().isForbidden());
    assertThat(count("select count(*) from llm.course_institutional_adoption where course_id = ?", course))
        .isZero();
  }

  @Test
  void aReadOnlyTeacherCannotRecordTheCourseDecision() throws Exception {
    UUID rubric = publishAsProfile(unique("Solo lectura"));
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/institutional-calibration";

    var request = asHumanTeacher(put(base + "/decision"), course)
        .content("{\"decision\":\"ACCEPTED\",\"rubric_version_id\":\"" + rubric + "\"}");
    CURSOS_SOLO_LECTURA.add(course);
    mvc.perform(request).andExpect(status().isForbidden());
    assertThat(count("select count(*) from llm.course_institutional_adoption where course_id = ?", course))
        .isZero();
  }

  @Test
  void twoAdminsConfirmingTheSameNewNameAtOnceCreateOnlyOneTemplate() throws Exception {
    String name = unique("Concurrente");
    var start = new java.util.concurrent.CountDownLatch(1);
    var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
    try {
      java.util.List<java.util.concurrent.Future<JsonNode>> results = new java.util.ArrayList<>();
      for (int i = 0; i < 2; i++) {
        String key = UUID.randomUUID().toString();
        results.add(pool.submit(() -> {
          start.await();
          var response = confirm(key, manual(name, null, BundleFixtures.bundle(3))).andReturn().getResponse();
          return BundleFixtures.MAPPER.createObjectNode().put("status", response.getStatus())
              .put("code", response.getContentAsString().contains("LLM_RUBRIC_NAME_TAKEN") ? "TAKEN" : "");
        }));
      }
      start.countDown();
      var first = results.get(0).get();
      var second = results.get(1).get();
      var statuses = java.util.List.of(first.path("status").asInt(), second.path("status").asInt());
      assertThat(statuses).containsExactlyInAnyOrder(201, 409);
      var rejected = first.path("status").asInt() == 409 ? first : second;
      assertThat(rejected.path("code").asText()).isEqualTo("TAKEN");
    } finally {
      pool.shutdownNow();
    }
    assertThat(count("select count(*) from llm.rubric_families where name = ? and scope = 'PLATFORM'"
        + " and course_id is null and deleted_at is null", name)).isEqualTo(1);
  }

  @Test
  void eachOrganizationHasItsOwnIdempotencyKeysAndTemplates() throws Exception {
    UUID other = UUID.randomUUID();
    certifiedCandidateOf(other);
    String sameKey = UUID.randomUUID().toString();
    try {
      var mine = body(confirm(sameKey, manual(unique("Mía"), null, BundleFixtures.bundle(3)))
          .andExpect(status().isCreated()));
      var theirs = body(mvc.perform(asHumanAdminOf(other, post(ADMIN + "/confirmations"))
          .header("Idempotency-Key", sameKey)
          .content(manual(unique("Ajena"), null, BundleFixtures.bundle(3)))).andExpect(status().isCreated()));

      assertThat(count("select count(*) from llm.rubric_version_v2 v join llm.rubric_families f on f.id = v.family_id"
          + " where v.id = ?::uuid and f.organization_id = ?", theirs.path("rubric_version_id").asText(), other))
          .isEqualTo(1);
      // Una versión ajena y una inexistente dan lo mismo aquí (409 "no publicada").
      for (String version : java.util.List.of(theirs.path("rubric_version_id").asText(),
          UUID.randomUUID().toString())) {
        mvc.perform(asHumanAdmin(post(TEMPLATES + "/" + version + "/golden-set-authoring/prompt-previews"))
            .content("{}"))
            .andExpect(status().isConflict());
      }
      var listedByOther = mvc.perform(asHumanAdminOf(other, get(TEMPLATES))).andReturn().getResponse()
          .getContentAsString();
      assertThat(listedByOther).doesNotContain(mine.path("rubric_version_id").asText());
    } finally {
      jdbc.update("delete from llm.evaluator_authoring_jobs where organization_id = ?", other);
      jdbc.update("update llm.model_deployments set calibration_target=false where credential_id in"
          + " (select id from llm.provider_credentials where organization_id = ?)", other);
      jdbc.update("update llm.rubric_families set deleted_at = now() where organization_id = ?", other);
    }
  }

  @Test
  void theAcceptedPromptIsStoredAsTheApprovedDetailedPromptAndTheAdminReadsItBack() throws Exception {
    ObjectNode request = (ObjectNode) BundleFixtures.MAPPER.readTree(
        manual(unique("ConPrompt"), null, BundleFixtures.bundle(3)));
    request.put("user_prompt", PROMPT);
    var created = body(confirm(UUID.randomUUID().toString(), request.toString()).andExpect(status().isCreated()));
    String rubric = created.path("rubric_version_id").asText();

    var read = body(mvc.perform(asHumanAdmin(get(TEMPLATES + "/" + rubric + "/detailed-prompt")))
        .andExpect(status().isOk()));

    assertThat(read.path("rubric_version_id").asText()).isEqualTo(rubric);
    assertThat(read.path("detailed_prompt").asText()).isEqualTo(PROMPT);
    assertThat(read.path("origin").asText()).isEqualTo("EDITED");
    assertThat(read.path("source").asText()).isEqualTo("APPROVED");
    assertThat(read.path("approved_by_user_id").asText()).isEqualTo(TEACHER.toString());
    assertThat(read.path("approved_at").asText()).isNotBlank();

    jdbc.update("update llm.rubric_families set deleted_at = now(), deleted_by_user_id = ? where id ="
        + " (select family_id from llm.rubric_version_v2 where id = ?::uuid)", TEACHER, rubric);
    mvc.perform(asHumanAdmin(get(TEMPLATES + "/" + rubric + "/detailed-prompt"))).andExpect(status().isNotFound());
  }

  @Test
  void aTemplateSavedBeforeApprovalExistedAnswersItsUserPromptWithoutApprovalData() throws Exception {
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, next_version, created_by_user_id,"
        + " organization_id) values (?, 'PLATFORM', null, ?, 2, ?, ?)", family, unique("Antigua"), TEACHER,
        TestOrganization.ID);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, name, rubric_kind, user_prompt,"
        + " created_by_user_id) values (?, ?, 1, 'Antigua', 'MODULAR_CUSTOM', 'Prompt de antes', ?)",
        version, family, TEACHER);

    var read = body(mvc.perform(asHumanAdmin(get(TEMPLATES + "/" + version + "/detailed-prompt")))
        .andExpect(status().isOk()));

    assertThat(read.path("detailed_prompt").asText()).isEqualTo("Prompt de antes");
    assertThat(read.path("source").asText()).isEqualTo("USER_PROMPT");
    assertThat(read.has("origin") && !read.path("origin").isNull()).isFalse();
    assertThat(read.has("approved_at") && !read.path("approved_at").isNull()).isFalse();
  }

  @Test
  void aTemplateWithoutAnyPromptOrOutsideThePlatformIsNotFoundAndATeacherIsRefused() throws Exception {
    var manualTemplate = publish(unique("SinPrompt"));
    mvc.perform(asHumanAdmin(get(TEMPLATES + "/" + manualTemplate.path("rubric_version_id").asText()
        + "/detailed-prompt"))).andExpect(status().isNotFound());
    UUID course = UUID.randomUUID();
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, next_version, created_by_user_id)"
        + " values (?, 'COURSE', ?, 2, ?)", family, course, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, name, rubric_kind, user_prompt,"
        + " created_by_user_id, detailed_prompt, detailed_prompt_origin, detailed_prompt_approved_at)"
        + " values (?, ?, 1, 'Del curso', 'MODULAR_CUSTOM', 'crudo', ?, 'aprobado', 'EDITED', now())",
        version, family, TEACHER);

    mvc.perform(asHumanAdmin(get(TEMPLATES + "/" + version + "/detailed-prompt"))).andExpect(status().isNotFound());
    mvc.perform(asHumanTeacher(get(TEMPLATES + "/" + version + "/detailed-prompt"), course))
        .andExpect(status().isForbidden());
  }
}
