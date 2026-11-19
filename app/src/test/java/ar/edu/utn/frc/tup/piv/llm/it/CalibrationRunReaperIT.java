package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationRunReaper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Una corrida que quedó en RUNNING tras un redeploy no tiene quién la lleve: el reaper la pasa a FAILED con un
 * diagnóstico claro y publica el hecho, sin tocar a las que siguen dentro de su tope de tiempo. */
class CalibrationRunReaperIT extends AbstractIntegrationIT {
  private static final String ORGANIZATION = "a0000000-0000-4000-8000-000000000001";

  @Autowired CalibrationRunReaper reaper;

  @Test
  void failsOnlyTheRunsThatOutlivedTwiceTheTimeBudgetAndPublishesTheFailure() {
    UUID course = UUID.randomUUID();
    UUID orphan = seedRun(course, "RUNNING", "interval '3 hours'");
    UUID fresh = seedRun(course, "RUNNING", "interval '1 minute'");
    UUID done = seedRun(course, "PASSED", "interval '3 hours'");

    assertThat(reaper.failAbandonedRuns()).isGreaterThanOrEqualTo(1);

    var closed = jdbc.queryForMap("select state, failure_code, failure_detail, finished_at is not null as finished"
        + " from llm.calibration_runs where id = ?", orphan);
    assertThat(closed).containsEntry("state", "FAILED").containsEntry("failure_code", "CALIBRATION_RUN_ABANDONED")
        .containsEntry("finished", true);
    assertThat((String) closed.get("failure_detail")).contains("Lanzá una calibración nueva");
    assertThat(stateOf(fresh)).isEqualTo("RUNNING");
    assertThat(stateOf(done)).isEqualTo("PASSED");
    assertThat(jdbc.queryForObject("select count(*) from llm.event_outbox where event_type = 'CALIBRATION_RUN_FAILED'"
        + " and payload::text like ?", Integer.class, "%" + orphan + "%")).isEqualTo(1);
    assertThat(reaper.failAbandonedRuns()).as("la segunda pasada no vuelve a cerrar ni a publicar").isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.event_outbox where event_type = 'CALIBRATION_RUN_FAILED'"
        + " and payload::text like ?", Integer.class, "%" + orphan + "%")).isEqualTo(1);
  }

  private String stateOf(UUID run) {
    return jdbc.queryForObject("select state from llm.calibration_runs where id = ?", String.class, run);
  }

  private UUID seedRun(UUID course, String state, String startedAgo) {
    UUID credential = UUID.randomUUID();
    UUID deployment = UUID.randomUUID();
    UUID rubricFamily = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    UUID goldenFamily = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    var encrypted = crypto.encrypt("{}");
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?::uuid)"
        + " on conflict do nothing", course, ORGANIZATION);
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key, display_name,"
        + " public_configuration, encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state)"
        + " values (?::uuid, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?, 'ACTIVE')",
        ORGANIZATION, credential, "reaper-" + credential, encrypted.value(), encrypted.nonce(), TEACHER);
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities, evaluator_state) values (?, ?, 'fake', '1', ?, 'provider-managed',"
        + " cast(? as jsonb), 'CANDIDATE')", deployment, credential, "reaper-model-" + credential,
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}");
    jdbc.update("insert into llm.rubric_families (id, scope, name, created_by_user_id, organization_id)"
        + " values (?, 'PLATFORM', ?, ?, ?::uuid)", rubricFamily, "reaper-r-" + rubricFamily, TEACHER, ORGANIZATION);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, state, created_by_user_id, name,"
        + " published_at) values (?, ?, 1, 'PUBLISHED', ?, 'Reaper', now())", rubric, rubricFamily, TEACHER);
    jdbc.update("insert into llm.golden_set_families (id, scope, name, next_version, created_by_user_id,"
        + " organization_id) values (?, 'PLATFORM', ?, 1, ?, ?::uuid)", goldenFamily, "reaper-g-" + goldenFamily,
        TEACHER, ORGANIZATION);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
        + " published_at) values (?, ?, 1, 'PUBLISHED', ?, now())", golden, goldenFamily, TEACHER);
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, started_at, finished_at)"
        + " values (?, ?, ?, ?, ?, cast(? as llm.calibration_state), 'MANUAL', ?, now() - " + startedAgo
        + ", case when ? = 'PASSED' then now() else null end)",
        run, course, rubric, golden, deployment, state, TEACHER, state);
    return run;
  }
}
