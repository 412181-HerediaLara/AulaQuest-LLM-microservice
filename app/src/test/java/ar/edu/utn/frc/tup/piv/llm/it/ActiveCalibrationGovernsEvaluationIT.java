package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseEvaluatorNoticeRepository;
import ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationScoreCorrectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Requisito de la decisión 8: nunca puede pasar que hay una calibración vigente y el evaluador no la usa.
 * Con una calibración ACTIVA y aprobada en un curso, un intento cerrado se evalúa con el equipo y el perfil
 * de ESA calibración (los deployments certificados de A, B y el árbitro, el perfil, las pautas del docente y
 * las reglas congeladas) y guarda su {@code calibration_run_id}. La asignación de la organización es solo el
 * default de los cursos sin calibrar: acá es OTRO modelo (el "decoy"), distinto del certificado, y nunca
 * puede responder en un curso calibrado ni antes ni después de que el administrador la cambie. Falla si el
 * evaluador usa el modelo global, el fake o la rúbrica institucional. */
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

  private static final String PAUTAS = "# Pautas del docente\n\nD1. Contar qué está haciendo cuenta como buen contexto.\n"
      + "D2. Describir el problema concreto cuenta como buen contexto.\nD3. Proponer un plan cuenta como buen contexto.";
  private static final String[] TEAM_FUNCTIONS = {"evaluator", "evaluator_b", "evaluator_arbiter"};

  @Autowired private AttemptEvaluationService evaluation;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationExecution execution;
  @Autowired private CalibrationActivationService activation;
  @Autowired private CalibrationSkillProfileSnapshotService profileSnapshots;
  @Autowired private SkillManagementUseCase skills;
  @Autowired private CourseEvaluatorNoticeRepository notices;
  @Autowired private CalibrationScoreCorrectionPort corrections;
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

    // El despliegue con que se llamó a cada miembro es el certificado, no el asignado a la función.
    assertThat(deploymentsSeenBy(ModelFunction.EVALUATOR)).containsOnly(scenario.deploymentA());
    assertThat(deploymentsSeenBy(ModelFunction.EVALUATOR_B)).containsOnly(scenario.deploymentB());

    // Lo publicado dice qué modelo evaluó: el certificado de A, no el global.
    var published = jdbc.queryForMap("select provider, model_version_id from llm.published_evaluations"
        + " where attempt_id = ?", scenario.attempt());
    assertThat(published.get("model_version_id")).isEqualTo(VALID);
    assertThat(published.get("provider")).isEqualTo("fake");
    assertThat((String) published.get("model_version_id")).isNotEqualTo(GLOBAL);

    // Las pautas del docente congeladas con la calibración están en el prompt de A y de B.
    assertThat(promptsOfA.getAllValues()).allSatisfy(prompts -> assertThat(prompts.system()).contains("D1.", "D2.", "D3."));
    assertThat(promptsOfB.getAllValues()).allSatisfy(prompts -> assertThat(prompts.system()).contains("D1.", "D2.", "D3."));
  }

  @Test
  void activatingTheCalibrationPinsItsCertifiedTeamAndOnlyALaterChangeOfTheGlobalOffersAnotherModel() {
    UUID admin = UUID.randomUUID();
    var scenario = calibratedCourse(VALID, PLAIN);

    // (1) Fijado al activar: A, B y el árbitro certificados quedan como los modelos del curso.
    assertThat(pinnedTeam(scenario.course())).containsOnly(
        org.assertj.core.api.Assertions.entry("evaluator", scenario.deploymentA()),
        org.assertj.core.api.Assertions.entry("evaluator_b", scenario.deploymentB()),
        org.assertj.core.api.Assertions.entry("evaluator_arbiter", scenario.deploymentArbiter()));
    assertThat(jdbc.queryForList("select distinct activation_state from llm.course_function_model_config"
        + " where course_cohort_id = ?", String.class, scenario.course())).containsExactly("ACTIVE");
    // (3) El curso se calibró con el modelo que tiene: no hay nada que ofrecerle.
    assertThat(notices.pending(scenario.course())).isEmpty();

    // El administrador cambia el global DESPUÉS de esa calibración: recién ahí propone otro modelo.
    UUID newGlobal = deployment(GLOBAL);
    setGlobal("evaluator", newGlobal);
    notices.pinAndNotify(decoy, newGlobal, admin);
    var notice = notices.pending(scenario.course()).orElseThrow();
    assertThat(notice.kept().id()).isEqualTo(scenario.deploymentA());
    assertThat(notice.kept().modelId()).isEqualTo(VALID);
    assertThat(notice.offered().id()).isEqualTo(newGlobal);

    // (4) Cambiar el global no cambió el modelo del curso calibrado: sigue evaluando con el certificado.
    assertThat(pinnedTeam(scenario.course())).containsEntry("evaluator", scenario.deploymentA());
    evaluate(scenario);
    var served = modelsByFunction(scenario);
    assertThat(served.get("EVALUATOR")).containsOnly(VALID);
    assertThat(served.get("EVALUATOR_B")).containsOnly(PLAIN);
    assertThat(jdbc.queryForObject("select model_version_id from llm.published_evaluations where attempt_id = ?",
        String.class, scenario.attempt())).isEqualTo(VALID);
  }

  @Test
  void evenIfTheAssignmentOfTheCourseIsLaterChangedTheActiveCalibrationKeepsEvaluatingWithItsCertifiedTeam() {
    var scenario = calibratedCourse(VALID, PLAIN);
    jdbc.update("update llm.course_function_model_config set model_deployment_id = ? where course_cohort_id = ?",
        decoy, scenario.course());

    evaluate(scenario);

    var served = modelsByFunction(scenario);
    assertThat(served.get("EVALUATOR")).containsOnly(VALID);
    assertThat(served.get("EVALUATOR_B")).containsOnly(PLAIN);
    assertThat(served.values().stream().flatMap(List::stream)).doesNotContain(GLOBAL);
    assertThat(jdbc.queryForObject("select model_version_id from llm.published_evaluations where attempt_id = ?",
        String.class, scenario.attempt())).isEqualTo(VALID);
  }

  @Test
  void aCourseWhoseGlobalChangedBeforeItsCalibrationGetsNoNoticeForTheModelItCalibrated() {
    var scenario = calibratedCourse(VALID, PLAIN);

    // El global ya coincide con el certificado: cambiarlo a ese mismo modelo no ofrece nada.
    notices.pinAndNotify(decoy, scenario.deploymentA(), UUID.randomUUID());

    assertThat(notices.pending(scenario.course())).isEmpty();
  }

  @Test
  void theCertifiedArbiterAnswersTheDisagreementsAndNeverTheGlobalOne() {
    var scenario = calibratedCourse(VALID, PLAIN, "fake-evaluator-invalid");
    // B discrepa de nivel con A en alguna dimensión (A no puede ser alto en una y bajo en la otra).
    var seenByB = new java.util.concurrent.CopyOnWriteArrayList<UUID>();
    doAnswer(call -> {
      seenByB.add(((ProfileSettings) call.getArgument(2)).deploymentId());
      return new ModelInvocationResult("{\"schemaVersion\":\"team-1.0\",\"dimensions\":["
          + "{\"unitId\":\"design\",\"level\":\"high\",\"score\":95,\"citation\":{\"turn\":0,\"text\":\"x\"}},"
          + "{\"unitId\":\"tests\",\"level\":\"low\",\"score\":20,\"citation\":{\"turn\":0,\"text\":\"x\"}}]}",
          "fake", PLAIN);
    }).when(models).invokeWithSettings(eq(ModelFunction.EVALUATOR_B), any(Prompts.class), any(ProfileSettings.class),
        any(Duration.class), anyList());

    evaluate(scenario);

    assertThat(seenByB).isNotEmpty().containsOnly(scenario.deploymentB());
    assertThat(deploymentsSeenBy(ModelFunction.EVALUATOR_ARBITER)).isNotEmpty().containsOnly(scenario.deploymentArbiter());
    org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where course_cohort_id = ? and function_key = 'EVALUATOR_ARBITER'",
        Integer.class, scenario.course()) > 0);
    assertThat(jdbc.queryForList("select model from llm.ai_call_log where course_cohort_id = ?"
        + " and function_key = 'EVALUATOR_ARBITER'", String.class, scenario.course()))
        .isNotEmpty().containsOnly("fake-evaluator-invalid");
  }

  @Test
  void theArbiterOfAnAttemptReadsTheSameContextAndConversationAsAAndBPlusTheirVerdicts() {
    var scenario = calibratedCourse(VALID, PLAIN, "fake-evaluator-invalid");
    bDisagreesWithA();

    evaluate(scenario);

    assertTheArbiterReadsWhatAAndBRead();
  }

  // El reintento de un intento diferido (DeferredEvaluationRetryWorker) llama a retry(), que llega al mismo
  // armado del prompt del equipo que evaluate(): el árbitro tiene que recibir lo mismo.
  @Test
  void theArbiterOfARetriedAttemptReadsTheSameContextAndConversationAsAAndBPlusTheirVerdicts() {
    var scenario = calibratedCourse(VALID, PLAIN, "fake-evaluator-invalid");
    bDisagreesWithA();

    // Como el worker: con el claim del intento tomado, llama a retry().
    var closed = closedAttempt(scenario);
    execution.initial(closed, () -> evaluation.retry(closed), () -> { });

    assertTheArbiterReadsWhatAAndBRead();
  }

  // B discrepa de nivel con A en alguna dimensión, así que el árbitro tiene que decidir.
  private void bDisagreesWithA() {
    doAnswer(call -> new ModelInvocationResult("{\"schemaVersion\":\"team-1.0\",\"dimensions\":["
        + "{\"unitId\":\"design\",\"level\":\"high\",\"score\":95,\"citation\":{\"turn\":0,\"text\":\"cita-de-B\"}},"
        + "{\"unitId\":\"tests\",\"level\":\"low\",\"score\":20,\"citation\":{\"turn\":0,\"text\":\"cita-de-B\"}}]}",
        "fake", PLAIN)).when(models).invokeWithSettings(eq(ModelFunction.EVALUATOR_B), any(Prompts.class),
        any(ProfileSettings.class), any(Duration.class), anyList());
  }

  private void assertTheArbiterReadsWhatAAndBRead() {
    var promptsOfA = ArgumentCaptor.forClass(Prompts.class);
    verify(models, atLeastOnce()).invokeWithSettings(eq(ModelFunction.EVALUATOR), promptsOfA.capture(),
        any(ProfileSettings.class), any(Duration.class), anyList());
    var promptsOfArbiter = ArgumentCaptor.forClass(Prompts.class);
    verify(models, atLeastOnce()).invokeWithSettings(eq(ModelFunction.EVALUATOR_ARBITER), promptsOfArbiter.capture(),
        any(ProfileSettings.class), any(Duration.class), anyList());
    assertThat(promptsOfArbiter.getAllValues()).isNotEmpty().allSatisfy(prompts -> {
      // Mismo contexto base que A y B: la rúbrica, las reglas congeladas, las pautas del docente.
      assertThat(prompts.system()).contains("criterio de diseño", "criterio de testing", FROZEN_RULE, "D1.", "D2.",
          "D3.").doesNotContain(LATER_RULE);
      // La conversación completa del alumno y los veredictos de A y de B con sus citas.
      assertThat(prompts.user()).contains("no entiendo mi recursión").contains("DIMENSIONES EN DESACUERDO")
          .contains("Evaluador A: nivel").contains("Evaluador B: nivel").contains("cita-de-B");
    });
    String contextOfA = promptsOfA.getAllValues().get(0).system();
    assertThat(promptsOfArbiter.getAllValues().get(0).system()).contains(
        contextOfA.substring(contextOfA.indexOf("- design"), contextOfA.indexOf("Respondé únicamente")).stripTrailing());
  }

  @Test
  void aDerivedRunInheritsTheSkillsTheRulesAndTheGuideOfItsOriginalSoTheAttemptSeesThem() {
    var original = calibratedCourse(VALID, PLAIN);
    freezeGuide(original.run(), FROZEN_GUIDE);
    UUID derived = corrections.createDerivedRun(new CalibrationScoreCorrectionPort.DerivedRunRequest(
        original.course(), original.run(), goldenOf(original.run()), null, UUID.randomUUID(), TEACHER));
    jdbc.update("update llm.calibration_runs set state = 'PASSED', finished_at = now(), inference_policy ="
        + " (select inference_policy from llm.calibration_runs where id = ?) where id = ?", original.run(), derived);
    jdbc.update("update llm.active_calibrations set calibration_run_id = ? where course_id = ?", derived, original.course());

    assertThat(jdbc.queryForList("select skill_key from llm.calibration_skill_snapshots where calibration_run_id = ?",
        String.class, derived)).hasSize(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.calibration_teacher_rule_sets where calibration_run_id = ?",
        Integer.class, derived)).isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.calibration_base_guides where calibration_run_id = ?",
        Integer.class, derived)).isEqualTo(1);

    evaluate(original);

    var promptsOfA = ArgumentCaptor.forClass(Prompts.class);
    verify(models, atLeastOnce()).invokeWithSettings(eq(ModelFunction.EVALUATOR), promptsOfA.capture(),
        any(ProfileSettings.class), any(Duration.class), anyList());
    assertThat(promptsOfA.getAllValues()).allSatisfy(prompts ->
        assertThat(prompts.system()).contains("D1.", "D2.", "D3.", FROZEN_RULE, FROZEN_GUIDE));
    assertThat(jdbc.queryForObject("select calibration_run_id from llm.published_evaluations where attempt_id = ?",
        UUID.class, original.attempt())).isEqualTo(derived);
  }

  @Test
  void aDerivedRunCreatedBeforeItInheritedItsSkillsStillShowsThePautasFrozenInItsProfile() {
    var original = calibratedCourse(VALID, PLAIN);
    // Una derivada anterior al arreglo: apunta al perfil con las skills pero no tiene sus filas.
    UUID legacy = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, finished_at, inference_policy, profile_snapshot_id,"
        + " parent_run_id) select ?, course_id, rubric_version_id, golden_set_version_id, model_deployment_id, 'PASSED',"
        + " reason, created_by_user_id, now(), inference_policy, profile_snapshot_id, id from llm.calibration_runs"
        + " where id = ?", legacy, original.run());
    jdbc.update("update llm.active_calibrations set calibration_run_id = ? where course_id = ?", legacy, original.course());
    assertThat(jdbc.queryForObject("select count(*) from llm.calibration_skill_snapshots where calibration_run_id = ?",
        Integer.class, legacy)).isZero();

    evaluate(original);

    var promptsOfA = ArgumentCaptor.forClass(Prompts.class);
    verify(models, atLeastOnce()).invokeWithSettings(eq(ModelFunction.EVALUATOR), promptsOfA.capture(),
        any(ProfileSettings.class), any(Duration.class), anyList());
    assertThat(promptsOfA.getAllValues()).allSatisfy(prompts -> assertThat(prompts.system()).contains("D1.", "D2.", "D3."));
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
    evaluation.evaluate(closedAttempt(scenario));
  }

  private ClosedAttempt closedAttempt(Scenario scenario) {
    ArrayNode transcript = json.createArrayNode();
    transcript.addObject().put("role", "student").put("content", "no entiendo mi recursión");
    return new ClosedAttempt(scenario.attempt(), scenario.course(), UUID.randomUUID(),
        UUID.randomUUID(), transcript);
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

  private UUID decoy;
  private final Map<String, UUID> savedGlobals = new java.util.HashMap<>();

  // La asignación de la organización es OTRO modelo que el certificado: si el evaluador la usara, se vería.
  @BeforeEach
  void organizationAssignsAnotherModelToEveryTeamFunction() {
    decoy = deployment(GLOBAL);
    for (String function : TEAM_FUNCTIONS) {
      var current = jdbc.queryForList("select model_deployment_id from llm.function_model_config"
          + " where organization_id = ? and function = ?", UUID.class, TestOrganization.ID, function);
      savedGlobals.put(function, current.isEmpty() ? null : current.get(0));
      setGlobal(function, decoy);
    }
  }

  @AfterEach
  void restoreTheOrganizationAssignment() {
    savedGlobals.forEach((function, deployment) -> {
      if (deployment == null) {
        jdbc.update("delete from llm.function_model_config where organization_id = ? and function = ?",
            TestOrganization.ID, function);
      } else {
        setGlobal(function, deployment);
      }
    });
    savedGlobals.clear();
  }

  private void setGlobal(String function, UUID deployment) {
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled)"
        + " values (?, ?, ?, true) on conflict (organization_id, function) do update set"
        + " model_deployment_id = excluded.model_deployment_id, enabled = true", TestOrganization.ID, function,
        deployment);
  }

  private Map<String, UUID> pinnedTeam(UUID course) {
    Map<String, UUID> team = new java.util.HashMap<>();
    jdbc.queryForList("select function, model_deployment_id from llm.course_function_model_config"
        + " where course_cohort_id = ?", course).forEach(row ->
        team.put((String) row.get("function"), (UUID) row.get("model_deployment_id")));
    return team;
  }

  private List<UUID> deploymentsSeenBy(ModelFunction function) {
    var settings = ArgumentCaptor.forClass(ProfileSettings.class);
    verify(models, atLeastOnce()).invokeWithSettings(eq(function), any(Prompts.class), settings.capture(),
        any(Duration.class), anyList());
    return settings.getAllValues().stream().map(ProfileSettings::deploymentId).toList();
  }

  private UUID goldenOf(UUID run) {
    return jdbc.queryForObject("select golden_set_version_id from llm.calibration_runs where id = ?", UUID.class, run);
  }

  private Scenario calibratedCourse(String modelA, String modelB) {
    return calibratedCourse(modelA, modelB, VALID);
  }

  // La calibración se activa por el camino real: al activarse fija a su equipo en el curso.
  private Scenario calibratedCourse(String modelA, String modelB, String modelArbiter) {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID rubric = publishedRubric(course);
    UUID deploymentA = deployment(modelA);
    UUID deploymentB = deployment(modelB);
    UUID deploymentArbiter = deployment(modelArbiter);
    UUID run = UUID.randomUUID();
    UUID golden = goldenSetVersion(course);
    Map<String, Object> policy = Map.of("profile", CERTIFIED.toAuditMap(), "seed", CERTIFIED.seedBase(),
        "team", Map.of("complete", true, "members", Map.of(
            "b", member(deploymentB, modelB),
            "arbiter", member(deploymentArbiter, modelArbiter))));
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, finished_at, inference_policy)"
        + " values (?, ?, ?, ?, ?, 'PASSED', 'MANUAL', ?, now(), cast(? as jsonb))",
        run, course, rubric, golden, deploymentA, TEACHER, toJson(policy));
    // Las pautas del docente que vieron A y B al calibrar: la foto de la corrida y su perfil.
    var pautas = skills.create(new SkillManagementUseCase.CreateCommand(
        "pautas-" + UUID.randomUUID().toString().substring(0, 8), "Pautas del docente", "pautas", "PRIVATE", PAUTAS,
        TEACHER, course));
    UUID profile = profileSnapshots.capture(new CalibrationSkillProfileSnapshotService.CaptureCommand(run, course,
        null, deploymentA, rubric, golden, List.of(pautas.skillVersionId()), "req-" + run, "trace"));
    jdbc.update("update llm.calibration_runs set profile_snapshot_id = ? where id = ?", profile, run);
    freezeRules(course, run);
    assertThat(activation.activateIfCurrent(course, run)).isTrue();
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
