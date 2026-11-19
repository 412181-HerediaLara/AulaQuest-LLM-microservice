package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.Prompts;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.ProfileSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideHash;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Requisito de la decisión 8: nunca puede pasar que hay una calibración vigente y el evaluador no la usa.
 * Con una calibración ACTIVA y aprobada en un curso, un intento cerrado se evalúa con el equipo y el perfil
 * de ESA calibración (los deployments certificados de A, B y el árbitro, el perfil y las reglas congeladas) y
 * guarda su {@code calibration_run_id}. Falla si el evaluador usa el modelo global, el fake o la rúbrica
 * institucional. */
// El contexto propio (con el espía) se cierra al terminar: sus consumidores de Kafka no deben seguir
// compitiendo por los eventos de los demás ITs.
@org.springframework.test.annotation.DirtiesContext(
    classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class ActiveCalibrationGovernsEvaluationIT extends AbstractIntegrationIT {
  private static final String VALID = "fake-evaluator-valid";
  private static final String PLAIN = "fake-evaluator";
  private static final String GLOBAL = "fake-evaluator-v1";
  private static final String FROZEN_RULE = "Contar solo lo que el alumno sostuvo por su cuenta";
  private static final String LATER_RULE = "Regla aprobada después de calibrar que no rige todavía";
  private static final String FROZEN_GUIDE = "**P1. Dueño.** GUIA-CONGELADA-CON-LA-CALIBRACION";
  private static final String LATER_GUIDE = "**P1. Dueño.** GUIA-PUBLICADA-DESPUES";
  /** El perfil que certificó la calibración: distinto, en cada campo, del perfil por defecto de la configuración. */
  private static final EvaluationProfile CERTIFIED =
      new EvaluationProfile("low", 3333, Duration.ofSeconds(45), true, 9000L, StagedScoringRule.defaults());

  @Autowired private AttemptEvaluationService evaluation;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationSkillsVersions calibrationVersions;
  @MockitoSpyBean private ModelInvocationService models;

  /** Lo que sembró el escenario. */
  private record Scenario(UUID course, UUID run, UUID rubric, UUID deploymentA, UUID deploymentB,
      UUID deploymentArbiter, UUID attempt) { }

  @Test
  void anActiveCalibrationGovernsTheAttemptWithItsTeamItsProfileAndItsFrozenRules() {
    var scenario = calibratedCourse(VALID, PLAIN);

    evaluate(scenario);

    // Se guarda con la corrida que rige y con su rúbrica, no con la institucional.
    var saved = jdbc.queryForMap("select calibration_run_id, rubric_version_id from llm.published_evaluations"
        + " where attempt_id = ?", scenario.attempt());
    assertThat(saved.get("calibration_run_id")).isEqualTo(scenario.run());
    assertThat(saved.get("rubric_version_id")).isEqualTo(scenario.rubric());

    // A corre con el perfil certificado: sus semillas, su tope, su razonamiento y temperatura 0.
    var promptsOfA = ArgumentCaptor.forClass(Prompts.class);
    var settingsOfA = ArgumentCaptor.forClass(ProfileSettings.class);
    verify(models, atLeastOnce()).invokeWithSettings(eq(ModelFunction.EVALUATOR), promptsOfA.capture(),
        settingsOfA.capture(), any(Duration.class), anyList());
    assertThat(settingsOfA.getAllValues()).isNotEmpty().allSatisfy(profile -> {
      assertThat(profile.certified().temperature()).isEqualTo(0d);
      assertThat(profile.certified().topP()).isEqualTo(1d);
      assertThat(profile.certified().structuredJson()).isTrue();
      assertThat(profile.certified().maxOutputTokens()).isEqualTo(CERTIFIED.maxOutputTokens());
      assertThat(profile.certified().reasoningEffort()).isEqualTo(CERTIFIED.reasoningEffort());
      assertThat(profile.certified().seed()).isBetween(9000L, 9004L);
    });

    // B corre con los settings de B, con la semilla del mismo perfil.
    var settingsOfB = ArgumentCaptor.forClass(ProfileSettings.class);
    var promptsOfB = ArgumentCaptor.forClass(Prompts.class);
    verify(models, atLeastOnce()).invokeWithSettings(eq(ModelFunction.EVALUATOR_B), promptsOfB.capture(),
        settingsOfB.capture(), any(Duration.class), anyList());
    assertThat(settingsOfB.getAllValues()).isNotEmpty().allSatisfy(profile -> {
      assertThat(profile.certified().temperature()).isEqualTo(0d);
      assertThat(profile.certified().seed()).isEqualTo(9000L);
    });

    // Los tres comparten el prompt del equipo, con las reglas congeladas y sin las posteriores.
    assertThat(promptsOfA.getAllValues()).allSatisfy(prompts ->
        assertThat(prompts.system()).contains(FROZEN_RULE).doesNotContain(LATER_RULE));
    assertThat(promptsOfB.getAllValues()).allSatisfy(prompts ->
        assertThat(prompts.system()).contains(FROZEN_RULE).doesNotContain(LATER_RULE));

    // Cada llamada la atendió el modelo certificado de su función, nunca el modelo global.
    var served = modelsByFunction(scenario);
    assertThat(served).containsKeys("EVALUATOR", "EVALUATOR_B");
    assertThat(served.get("EVALUATOR")).containsOnly(VALID);
    assertThat(served.get("EVALUATOR_B")).containsOnly(PLAIN);
    assertThat(served.values().stream().flatMap(List::stream)).doesNotContain(GLOBAL);
  }

  @Test
  void aCertifiedBThatKeepsFailingLeavesTheNoteInDoubtAfterOneRetryNeverTheNoteOfAAlone() {
    var scenario = calibratedCourse(VALID, "fake-evaluator-invalid");

    evaluate(scenario);

    var promptsOfB = ArgumentCaptor.forClass(Prompts.class);
    verify(models, org.mockito.Mockito.times(2)).invokeWithSettings(eq(ModelFunction.EVALUATOR_B),
        promptsOfB.capture(), any(ProfileSettings.class), any(Duration.class), anyList());
    var doubt = jdbc.queryForMap("select d.state, d.calibration_run_id, d.disagreeing_dimensions::text as dims"
        + " from llm.evaluation_doubts d where d.attempt_id = ?", scenario.attempt());
    assertThat(doubt.get("state")).isEqualTo("UNDER_REVIEW");
    assertThat(doubt.get("calibration_run_id")).isEqualTo(scenario.run());
    assertThat((String) doubt.get("dims")).contains("design").contains("tests");
    // Lo que se publica es el aviso de revisión, no una nota firme.
    assertThat(jdbc.queryForList("select event_type from llm.event_outbox where message_key = ?",
        String.class, scenario.attempt().toString())).containsExactly("SCORE_UNDER_REVIEW");
  }

  @Test
  void theEvaluatorUsesTheBaseGuideTheCalibrationFrozenNotALaterPublicationAndTheCourseIsMarkedToRecalibrate() {
    var scenario = calibratedCourse(VALID, PLAIN);
    freezeGuide(scenario.run(), FROZEN_GUIDE);
    publishGuide(LATER_GUIDE);

    assertThat(calibrationVersions.isBaseGuideOutdated(scenario.run(), scenario.course())).isTrue();
    assertThat(calibrationVersions.isGoverningOutdated(scenario.run(), scenario.course())).isTrue();

    evaluate(scenario);

    var promptsOfA = ArgumentCaptor.forClass(Prompts.class);
    verify(models, atLeastOnce()).invokeWithSettings(eq(ModelFunction.EVALUATOR), promptsOfA.capture(),
        any(ProfileSettings.class), any(Duration.class), anyList());
    var promptsOfB = ArgumentCaptor.forClass(Prompts.class);
    verify(models, atLeastOnce()).invokeWithSettings(eq(ModelFunction.EVALUATOR_B), promptsOfB.capture(),
        any(ProfileSettings.class), any(Duration.class), anyList());
    // A y B ven la guía con la que se certificó, con el piso primero y antes de las reglas del docente.
    for (var prompts : java.util.stream.Stream.concat(promptsOfA.getAllValues().stream(),
        promptsOfB.getAllValues().stream()).toList()) {
      assertThat(prompts.system()).contains(FROZEN_GUIDE).doesNotContain(LATER_GUIDE);
      assertThat(prompts.system().indexOf(FROZEN_GUIDE)).isLessThan(prompts.system().indexOf(FROZEN_RULE));
    }
  }

  @Test
  void aCourseWhoseCalibrationFrozeTheCurrentGuideIsNotMarkedAndAnUnfrozenOneUsesTheCurrentGuide() {
    var scenario = calibratedCourse(VALID, PLAIN);
    freezeGuide(scenario.run(), FROZEN_GUIDE);

    assertThat(calibrationVersions.isBaseGuideOutdated(scenario.run(), scenario.course())).isFalse();

    var legacy = calibratedCourse(VALID, PLAIN);
    publishGuide(LATER_GUIDE);
    assertThat(calibrationVersions.isBaseGuideOutdated(legacy.run(), legacy.course())).isFalse();
    evaluate(legacy);

    var promptsOfA = ArgumentCaptor.forClass(Prompts.class);
    verify(models, atLeastOnce()).invokeWithSettings(eq(ModelFunction.EVALUATOR), promptsOfA.capture(),
        any(ProfileSettings.class), any(Duration.class), anyList());
    assertThat(promptsOfA.getAllValues()).allSatisfy(prompts -> assertThat(prompts.system()).contains(LATER_GUIDE));
  }

  // La organización publica versiones de su guía (el número siguiente al último, porque la base se comparte
  // entre tests); la corrida congela la que estaba vigente al empezar.
  private UUID publishGuide(String text) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.evaluator_base_guide_versions (id, organization_id, version, source, body,"
        + " content_hash, reason, created_by) values (?, ?, (select coalesce(max(version), 0) + 1 from"
        + " llm.evaluator_base_guide_versions where organization_id = ?), 'ORGANIZATION', ?, ?, 'prueba', ?)", id,
        TestOrganization.ID, TestOrganization.ID, text, BaseGuideHash.of(text), TEACHER);
    return id;
  }

  private void freezeGuide(UUID run, String text) {
    UUID id = publishGuide(text);
    jdbc.update("insert into llm.calibration_base_guides (calibration_run_id, organization_id, guide_version_id,"
        + " version, content_hash) select ?, organization_id, id, version, content_hash"
        + " from llm.evaluator_base_guide_versions where id = ?", run, id);
  }

  private void evaluate(Scenario scenario) {
    ArrayNode transcript = json.createArrayNode();
    transcript.addObject().put("role", "student").put("content", "no entiendo mi recursión");
    evaluation.evaluate(new ClosedAttempt(scenario.attempt(), scenario.course(), UUID.randomUUID(),
        UUID.randomUUID(), transcript));
  }

  /** Modelos que respondieron cada función del intento, según el registro de llamadas. */
  private Map<String, List<String>> modelsByFunction(Scenario scenario) {
    org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where course_cohort_id = ? and function_key = 'EVALUATOR_B'",
        Integer.class, scenario.course()) > 0);
    var rows = jdbc.queryForList("select function_key, model from llm.ai_call_log where course_cohort_id = ?",
        scenario.course());
    return rows.stream().collect(java.util.stream.Collectors.groupingBy(
        row -> (String) row.get("function_key"),
        java.util.stream.Collectors.mapping(row -> (String) row.get("model"),
            java.util.stream.Collectors.toList())));
  }

  private Scenario calibratedCourse(String modelA, String modelB) {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID rubric = publishedRubric(course);
    UUID deploymentA = deployment(modelA);
    UUID deploymentB = deployment(modelB);
    UUID deploymentArbiter = deployment(VALID);
    UUID run = UUID.randomUUID();
    Map<String, Object> policy = Map.of("profile", CERTIFIED.toAuditMap(), "seed", CERTIFIED.seedBase(),
        "team", Map.of("members", Map.of(
            "EVALUATOR_B", member(deploymentB, modelB),
            "ARBITER", member(deploymentArbiter, VALID))));
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, finished_at, inference_policy)"
        + " values (?, ?, ?, ?, ?, 'PASSED', 'MANUAL', ?, now(), cast(? as jsonb))",
        run, course, rubric, goldenSetVersion(course), deploymentA, TEACHER, toJson(policy));
    jdbc.update("insert into llm.active_calibrations (course_id, calibration_run_id, activated_by_user_id)"
        + " values (?, ?, ?)", course, run, TEACHER);
    // El curso corrige con los modelos que la calibración certificó: A, B y el árbitro.
    assign(course, "evaluator", deploymentA);
    assign(course, "evaluator_b", deploymentB);
    assign(course, "evaluator_arbiter", deploymentArbiter);
    freezeRules(course, run);
    return new Scenario(course, run, rubric, deploymentA, deploymentB, deploymentArbiter, UUID.randomUUID());
  }

  private static Map<String, Object> member(UUID deployment, String model) {
    return Map.of("deploymentId", deployment.toString(), "provider", "fake", "model", model, "modelVersion", "v1");
  }

  private String toJson(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
      throw new IllegalStateException(failure);
    }
  }

  private void assign(UUID course, String function, UUID deployment) {
    jdbc.update("insert into llm.course_function_model_config (course_cohort_id, function, model_deployment_id,"
        + " activation_state, updated_by_user_id) values (?, ?, ?, 'ACTIVE', ?)", course, function, deployment,
        TEACHER);
  }

  private UUID deployment(String modelId) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities, evaluator_state, state) values (?, ?, 'fake', '1', ?, 'v1',"
        + " '{}'::jsonb, 'CANDIDATE', 'ENABLED')", id, FAKE_CREDENTIAL, modelId);
    return id;
  }

  /** Una regla aprobada que entró en la versión 1 (congelada por la corrida) y otra en la 2 (posterior). */
  private void freezeRules(UUID course, UUID run) {
    UUID originAttempt = UUID.randomUUID();
    UUID originEvaluation = UUID.randomUUID();
    jdbc.update("insert into llm.published_evaluations (id, attempt_id, course_cohort_id, learner_id,"
        + " rubric_version_id, rubric_kind, provider, model_version_id, prompt_version, policy_version,"
        + " evaluated_content_hash, score, organization_id)"
        + " values (?, ?, ?, ?, '10000000-0000-0000-0000-000000000002', 'MODULAR_CUSTOM', 'fake', 'fake', 'p', 'p',"
        + " ?, 80, ?)", originEvaluation, originAttempt, course, UUID.randomUUID(), "a".repeat(64),
        TestOrganization.ID);
    jdbc.update("insert into llm.evaluation_doubts (attempt_id, evaluation_id, organization_id, course_cohort_id,"
        + " state, repetitions, release_due_at, resolved_at, resolved_by)"
        + " values (?, ?, ?, ?, 'CONFIRMED', '[{},{}]'::jsonb, now(), now(), ?)", originAttempt, originEvaluation,
        TestOrganization.ID, course, TEACHER);
    for (long version : new long[] {1L, 2L}) {
      jdbc.update("insert into llm.teacher_rule_sets (organization_id, course_cohort_id, version, created_by)"
          + " values (?, ?, ?, ?)", TestOrganization.ID, course, version, TEACHER);
    }
    UUID frozen = rule(course, originAttempt, FROZEN_RULE, 1L);
    rule(course, originAttempt, LATER_RULE, 2L);
    jdbc.update("insert into llm.teacher_rule_set_members (organization_id, course_cohort_id, version, rule_id,"
        + " criterion, dimension) values (?, ?, 1, ?, ?, null)", TestOrganization.ID, course, frozen, FROZEN_RULE);
    jdbc.update("insert into llm.calibration_teacher_rule_sets (calibration_run_id, organization_id,"
        + " course_cohort_id, version) values (?, ?, ?, 1)", run, TestOrganization.ID, course);
  }

  private UUID rule(UUID course, UUID originAttempt, String criterion, long version) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.teacher_evaluator_rules (id, organization_id, course_cohort_id, origin_attempt_id,"
        + " criterion, dimension, state, proposed_by, approved_by, entered_version)"
        + " values (?, ?, ?, ?, ?, null, 'APPROVED', 'SYSTEM', ?, ?)", id, TestOrganization.ID, course,
        originAttempt, criterion, TEACHER, version);
    return id;
  }

  private UUID publishedRubric(UUID course) {
    UUID family = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, created_by_user_id, organization_id)"
        + " values (?, 'COURSE', ?, ?, ?, ?)", family, course, "RF-" + family, TEACHER, TestOrganization.ID);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, name, rubric_kind,"
        + " created_by_user_id) values (?, ?, 1, 'Rúbrica del docente', 'MODULAR_CUSTOM', ?)",
        rubric, family, TEACHER);
    jdbc.update("insert into llm.rubric_custom_dimensions (rubric_version_id, dimension_key, label, criterion,"
        + " weight, anchors) values (?, 'design', 'Diseño', 'criterio de diseño', 60, '{}'::jsonb),"
        + " (?, 'tests', 'Testing', 'criterio de testing', 40, '{}'::jsonb)", rubric, rubric);
    jdbc.update("update llm.rubric_version_v2 set state = 'PUBLISHED', published_at = now() where id = ?", rubric);
    return rubric;
  }

  private UUID goldenSetVersion(UUID course) {
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id, organization_id)"
        + " values (?, 'COURSE', ?, ?, ?, ?)", family, course, "GF-" + family, TEACHER, TestOrganization.ID);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
        + " published_at) values (?, ?, 1, 'PUBLISHED', ?, now())", version, family, TEACHER);
    return version;
  }
}
