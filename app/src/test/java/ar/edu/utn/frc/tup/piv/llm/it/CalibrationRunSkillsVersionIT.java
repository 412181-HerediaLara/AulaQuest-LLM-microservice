package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillCatalogRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** La versión de skills con la que corre una calibración, contra Postgres real:
 * se guarda en la corrida y una corrida hecha con otras skills no se activa. */
class CalibrationRunSkillsVersionIT extends AbstractIntegrationIT {

  @Autowired private EvaluatorSkillCatalogRepository skills;
  @Autowired private CalibrationActivationService activation;

  @Test
  void theVersionIsStoredInTheRunAndReadBack() {
    UUID course = UUID.randomUUID();
    UUID runId = seedPassedRun(course);

    assertThat(skills.findCalibrationSkillsVersion(runId)).isEmpty();
    skills.saveCalibrationSkillsVersion(runId, "a".repeat(64));

    assertThat(skills.findCalibrationSkillsVersion(runId)).contains("a".repeat(64));
  }

  @Test
  void activatingARunCalibratedWithOtherSkillsIsRejectedAndTheRunExpires() {
    UUID course = UUID.randomUUID();
    UUID runId = seedPassedRun(course);
    skills.saveCalibrationSkillsVersion(runId, "0".repeat(64));
    CallerIdentity actor = new CallerIdentity("courses-service", TEACHER, "req", "trace");

    assertThatThrownBy(
            () -> activation.activateAndMigrate(course, runId, actor, "token", Set.of()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("otro conjunto de skills");

    assertThat(stateOf(runId)).isEqualTo("EXPIRED");
    assertThat(expirationReasonOf(runId)).isEqualTo("SKILLS_CHANGED");
  }

  @Test
  void aRunWithoutRecordedVersionKeepsTheCurrentBehaviour() {
    UUID course = UUID.randomUUID();
    UUID runId = seedPassedRun(course);
    CallerIdentity actor = new CallerIdentity("courses-service", TEACHER, "req", "trace");

    assertThatThrownBy(
            () -> activation.activateAndMigrate(course, runId, actor, "token", Set.of()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Confirmación de migración inválida");

    assertThat(stateOf(runId)).isEqualTo("PASSED");
  }

  private String stateOf(UUID runId) {
    return jdbc.queryForObject(
        "select state::text from llm.calibration_runs where id = ?", String.class, runId);
  }

  private String expirationReasonOf(UUID runId) {
    return jdbc.queryForObject(
        "select expiration_reason from llm.calibration_runs where id = ?", String.class, runId);
  }

  /** Deja una corrida PASSED para el curso; devuelve su id. */
  private UUID seedPassedRun(UUID courseId) {
    UUID adapterId = UUID.randomUUID();
    UUID depId = UUID.randomUUID();
    UUID rubricFamilyId = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    UUID goldenFamilyId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    jdbc.update(
        "insert into llm.model_adapters (id, provider, created_by_user_id) values (?,?,?)",
        adapterId, "run-skills-" + adapterId, TEACHER);
    jdbc.update(
        "insert into llm.model_deployments (id, adapter_id, model_id, model_version,"
            + " provider_key) values (?, ?, 'run-skills-model', 'v1', 'fake')",
        depId, adapterId);
    jdbc.update(
        "insert into llm.rubric_families (id, scope, name, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        rubricFamilyId, "run-skills-rubric-" + rubricFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, state,"
            + " created_by_user_id, name, published_at) values (?,?,1,'PUBLISHED',?,?,now())",
        rubricId, rubricFamilyId, TEACHER, "Run skills rubric");
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, name, next_version, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, 1, ?, 'a0000000-0000-4000-8000-000000000001')",
        goldenFamilyId, "run-skills-golden-" + goldenFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state,"
            + " created_by_user_id, published_at) values (?,?,1,'PUBLISHED',?,now())",
        goldenId, goldenFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.calibration_runs (id, course_id, rubric_version_id,"
            + " golden_set_version_id, model_deployment_id, state, reason, created_by_user_id,"
            + " finished_at) values (?,?,?,?,?,'PASSED','MANUAL',?,now())",
        runId, courseId, rubricId, goldenId, depId, TEACHER);
    return runId;
  }
}
