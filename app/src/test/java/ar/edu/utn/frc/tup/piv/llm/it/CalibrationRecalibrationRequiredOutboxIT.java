package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationExpirationService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Verifica con PostgreSQL real que al expirar una corrida PLATFORM sin
 * activación vigente se registra un único hecho CALIBRATION_RECALIBRATION_REQUIRED
 * en el outbox transaccional (D-165). */
class CalibrationRecalibrationRequiredOutboxIT extends AbstractIntegrationIT {

  @Autowired private CalibrationExpirationService expirationService;

  private final java.util.List<UUID> createdRuns = new java.util.ArrayList<>();
  private final java.util.List<UUID> createdGoldenFamilies = new java.util.ArrayList<>();
  private final java.util.List<UUID> createdGoldenVersions = new java.util.ArrayList<>();
  private final java.util.List<UUID> createdRubricFamilies = new java.util.ArrayList<>();
  private final java.util.List<UUID> createdRubricVersions = new java.util.ArrayList<>();

  @AfterEach
  void cleanup() {
    for (UUID runId : createdRuns) {
      jdbc.update("delete from llm.event_outbox where message_key = ?", runId.toString());
      jdbc.update("delete from llm.calibration_runs where id = ?", runId);
    }
    for (UUID version : createdGoldenVersions) {
      jdbc.update("delete from llm.golden_set_versions where id = ?", version);
    }
    for (UUID family : createdGoldenFamilies) {
      jdbc.update("delete from llm.golden_set_families where id = ?", family);
    }
    for (UUID version : createdRubricVersions) {
      jdbc.update("delete from llm.rubric_version_v2 where id = ?", version);
    }
    for (UUID family : createdRubricFamilies) {
      jdbc.update("delete from llm.rubric_families where id = ?", family);
    }
    createdRuns.clear();
    createdGoldenFamilies.clear();
    createdGoldenVersions.clear();
    createdRubricFamilies.clear();
    createdRubricVersions.clear();
  }

  @Test
  void emitsASingleRecalibrationRequiredRowWhenAPlatformRunExpiresWithoutAnActiveCourse() {
    UUID rubricFamily = UUID.randomUUID();
    UUID rubricVersion = UUID.randomUUID();
    UUID goldenFamily = UUID.randomUUID();
    UUID goldenVersion = UUID.randomUUID();
    UUID runId = UUID.randomUUID();

    jdbc.update(
        "insert into llm.rubric_families (id, scope, name, next_version, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', 'familia IT D-165', 2, ?, 'a0000000-0000-4000-8000-000000000001')",
        rubricFamily,
        TEACHER);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, name, state,"
            + " created_by_user_id) values (?, ?, 1, 'rubrica IT D-165', 'DRAFT', ?)",
        rubricVersion,
        rubricFamily,
        TEACHER);
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', null, 'golden IT D-165', ?, 'a0000000-0000-4000-8000-000000000001')",
        goldenFamily,
        TEACHER);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state, revision,"
            + " created_by_user_id) values (?, ?, 1, 'DRAFT', 1, ?)",
        goldenVersion,
        goldenFamily,
        TEACHER);
    jdbc.update(
        "insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
            + " model_deployment_id, state, reason, progress, created_by_user_id, stage, finished_at)"
            + " values (?, null, ?, ?, ?, 'PASSED', 'MANUAL', 100, ?, 'PLATFORM', now())",
        runId,
        rubricVersion,
        goldenVersion,
        fakeDeployment("evaluator"),
        TEACHER);

    createdRuns.add(runId);
    createdRubricVersions.add(rubricVersion);
    createdRubricFamilies.add(rubricFamily);
    createdGoldenVersions.add(goldenVersion);
    createdGoldenFamilies.add(goldenFamily);

    expirationService.expireByRubric(rubricFamily);

    Map<String, Object> row =
        jdbc.queryForMap(
            "select event_type, message_key, request_id, traceparent,"
                + " payload->>'scope' as scope, payload->>'reasonCode' as reason_code,"
                + " payload->>'calibrationRunId' as run_id from llm.event_outbox"
                + " where message_key = ?",
            runId.toString());
    assertThat(row.get("event_type")).isEqualTo("CALIBRATION_RECALIBRATION_REQUIRED");
    assertThat(row.get("message_key")).isEqualTo(runId.toString());
    assertThat(row.get("scope")).isEqualTo("PLATFORM");
    assertThat(row.get("reason_code")).isEqualTo("NEW_RUBRIC_VERSION");
    assertThat(row.get("run_id")).isEqualTo(runId.toString());
    assertThat((String) row.get("request_id")).isNotBlank();

    Integer count =
        jdbc.queryForObject(
            "select count(*) from llm.event_outbox where message_key = ?",
            Integer.class,
            runId.toString());
    assertThat(count).isEqualTo(1);
    String state =
        jdbc.queryForObject(
            "select state from llm.calibration_runs where id = ?", String.class, runId);
    assertThat(state).isEqualTo("EXPIRED");
  }
}
