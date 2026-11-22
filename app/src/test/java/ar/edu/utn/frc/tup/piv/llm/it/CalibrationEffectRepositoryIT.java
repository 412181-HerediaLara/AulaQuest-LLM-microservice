package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationEffectRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationMetricsRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEffectPort.Baseline;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;

/** V322 y el repositorio del efecto contra la base real: la respuesta "sin paquete" se guarda por
 * hash de entrada y organización, y el efecto de la corrida se suma a su política de inferencia. */
class CalibrationEffectRepositoryIT extends AbstractIntegrationIT {
  private final String hashA = hash();
  private final String hashB = hash();

  @Autowired CalibrationEffectRepository effects;
  @Autowired CalibrationMetricsRepository metrics;

  // La base se comparte entre pruebas: cada una usa sus propios hashes.
  private static String hash() {
    return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "").substring(0, 64);
  }

  private UUID newRun() {
    UUID courseId = UUID.randomUUID();
    ownCourse(courseId);
    UUID rubricFamily = UUID.randomUUID();
    UUID goldenFamily = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    UUID adapterId = UUID.randomUUID();
    UUID deploymentId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families(id,scope,course_id,name,next_version,created_by_user_id,"
        + "organization_id) values (?,'COURSE',?,?,2,?, 'a0000000-0000-4000-8000-000000000001')",
        rubricFamily, courseId, "effect-rubric-" + rubricFamily, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2(id,family_id,version_no,state,created_by_user_id,"
        + "published_at,name) values (?, ?, 1, 'PUBLISHED', ?, now(), 'Effect rubric')", rubricId, rubricFamily,
        TEACHER);
    jdbc.update("insert into llm.golden_set_families(id,scope,course_id,name,next_version,created_by_user_id,"
        + "organization_id) values (?,'COURSE',?,?,2,?, 'a0000000-0000-4000-8000-000000000001')",
        goldenFamily, courseId, "effect-golden-" + goldenFamily, TEACHER);
    jdbc.update("insert into llm.golden_set_versions(id,family_id,version_no,state,created_by_user_id,"
        + "published_at) values (?, ?, 1, 'PUBLISHED', ?, now())", goldenId, goldenFamily, TEACHER);
    jdbc.update("insert into llm.model_adapters(id,provider,created_by_user_id) values (?, ?, ?)", adapterId,
        "effect-adapter-" + adapterId, TEACHER);
    jdbc.update("insert into llm.model_deployments(id,adapter_id,model_id,model_version,provider_key)"
        + " values (?, ?, 'effect-model', 'v1', 'fake')", deploymentId, adapterId);
    jdbc.update("insert into llm.calibration_runs(id,course_id,rubric_version_id,golden_set_version_id,"
        + "model_deployment_id,reason,created_by_user_id) values (?, ?, ?, ?, ?, 'MANUAL', ?)", runId, courseId,
        rubricId, goldenId, deploymentId, TEACHER);
    return runId;
  }

  @Test
  void aWithoutAnswerRoundTripsByHashAndTheFirstOneStays() {
    UUID run = newRun();
    UUID other = newRun();
    Baseline stored = new Baseline(Map.of("AUTONOMY", 60, "CLARITY", 90), false);

    effects.saveBaseline(run, hashA, stored);
    effects.saveBaseline(other, hashA, new Baseline(Map.of("AUTONOMY", 25), true));
    effects.saveBaseline(run, hashB, new Baseline(Map.of("AUTONOMY", 25), true));

    var found = effects.findBaselines(other, List.of(hashA, hashB, hash()));
    assertThat(found).containsOnlyKeys(hashA, hashB);
    assertThat(found.get(hashA)).isEqualTo(stored);
    assertThat(found.get(hashB).doubtful()).isTrue();
    assertThat(effects.findBaselines(run, List.of())).isEmpty();
    assertThat(jdbc.queryForObject("select source_run_id from llm.calibration_effect_baselines"
        + " where input_hash = ?", UUID.class, hashA)).isEqualTo(run);
  }

  @Test
  void theAnswerIsNotSharedWithAnotherOrganization() {
    UUID run = newRun();
    effects.saveBaseline(run, hashA, new Baseline(Map.of("AUTONOMY", 60), false));
    jdbc.update("update llm.calibration_effect_baselines set organization_id = ? where input_hash = ?",
        UUID.randomUUID(), hashA);

    assertThat(effects.findBaselines(run, List.of(hashA))).isEmpty();
  }

  @Test
  void theTableRejectsAMalformedHashAndEmptyScores() {
    UUID org = UUID.randomUUID();
    assertThatThrownBy(() -> jdbc.update("insert into llm.calibration_effect_baselines"
        + " (organization_id, input_hash, scores) values (?, 'corto', '{\"A\":1}'::jsonb)", org))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.update("insert into llm.calibration_effect_baselines"
        + " (organization_id, input_hash, scores) values (?, ?, '{}'::jsonb)", org, hashA))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void theEffectIsAddedToTheInferencePolicyWithoutLosingTheRest() {
    UUID run = newRun();
    assertThat(metrics.findEffect(run)).isEmpty();
    jdbc.update("update llm.calibration_runs set inference_policy = '{\"version\":\"runtime-v2\"}'::jsonb"
        + " where id = ?", run);

    effects.recordEffect(run, CalibrationEffect.compare(
        new CalibrationEffect.Measurement(new BigDecimal("3.0000"), new BigDecimal("0.7500")),
        new CalibrationEffect.Measurement(new BigDecimal("8.5000"), null), new BigDecimal("0.5")));

    var effect = metrics.findEffect(run).orElseThrow();
    assertThat(effect.verdict()).isEqualTo(CalibrationEffect.Verdict.ACERCA);
    assertThat(effect.difference()).isEqualByComparingTo("-5.5");
    assertThat(effect.withPackage().distance()).isEqualByComparingTo("3");
    assertThat(effect.withPackage().levelAgreement()).isEqualByComparingTo("0.75");
    assertThat(effect.withoutPackage().levelAgreement()).isNull();
    assertThat(jdbc.queryForObject("select inference_policy->>'version' from llm.calibration_runs where id = ?",
        String.class, run)).isEqualTo("runtime-v2");
  }

  @Test
  void aRunWithoutPolicyAlsoStoresTheEffect() {
    UUID run = newRun();
    effects.recordEffect(run, CalibrationEffect.compare(
        new CalibrationEffect.Measurement(BigDecimal.ONE, null), new CalibrationEffect.Measurement(BigDecimal.ONE, null)));

    assertThat(metrics.findEffect(run).orElseThrow().verdict()).isEqualTo(CalibrationEffect.Verdict.SIN_EFECTO);
  }
}
