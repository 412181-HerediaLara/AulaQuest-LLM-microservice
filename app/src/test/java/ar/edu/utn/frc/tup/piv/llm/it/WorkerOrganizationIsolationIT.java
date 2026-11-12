package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationExpirationAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.service.RecalibrationTriggerService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The jobs that run without a request act on one organization at a time: expiring by time uses
 * the expiration days of the run's own organization and a model change recalibrates only the
 * courses of the organization that owns the model. */
class WorkerOrganizationIsolationIT extends AbstractIntegrationIT {
  @Autowired CalibrationExpirationAdapter expirations;
  @Autowired RecalibrationTriggerService recalibrations;

  private final UUID orgA = UUID.randomUUID();
  private final UUID orgB = UUID.randomUUID();

  private record Seeded(UUID course, UUID run, UUID deployment, UUID rubricFamily, UUID goldenFamily) { }

  private Seeded seed(UUID org, Integer expirationDays) {
    UUID course = UUID.randomUUID();
    UUID credential = UUID.randomUUID();
    UUID deployment = UUID.randomUUID();
    UUID rubricFamily = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    UUID goldenFamily = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    var encrypted = crypto.encrypt("{}");
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", course, org);
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key, display_name,"
        + " public_configuration, encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state)"
        + " values (?, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?, 'ACTIVE')",
        org, credential, "worker-" + credential, encrypted.value(), encrypted.nonce(), TEACHER);
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities, evaluator_state) values (?, ?, 'fake', '1', ?, 'provider-managed',"
        + " cast(? as jsonb), 'CANDIDATE')", deployment, credential, "worker-model-" + credential,
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}");
    jdbc.update("insert into llm.rubric_families (id, scope, name, created_by_user_id, organization_id)"
        + " values (?, 'PLATFORM', ?, ?, ?)", rubricFamily, "worker-r-" + rubricFamily, TEACHER, org);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, state, created_by_user_id, name,"
        + " published_at) values (?, ?, 1, 'PUBLISHED', ?, 'Worker', now())", rubric, rubricFamily, TEACHER);
    jdbc.update("insert into llm.golden_set_families (id, scope, name, next_version, created_by_user_id,"
        + " organization_id) values (?, 'PLATFORM', ?, 1, ?, ?)", goldenFamily, "worker-g-" + goldenFamily,
        TEACHER, org);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
        + " published_at) values (?, ?, 1, 'PUBLISHED', ?, now())", golden, goldenFamily, TEACHER);
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, finished_at)"
        + " values (?, ?, ?, ?, ?, 'PASSED', 'MANUAL', ?, now() - interval '10 days')",
        run, course, rubric, golden, deployment, TEACHER);
    jdbc.update("insert into llm.active_calibrations (course_id, calibration_run_id, activated_by_user_id,"
        + " activated_at) values (?, ?, ?, now() - interval '2 months')", course, run, TEACHER);
    jdbc.update("insert into llm.institutional_calibration_profiles (organization_id, golden_set_version_id,"
        + " rubric_version_id, configured_by_user_id, expiration_days) values (?, ?, ?, ?, ?)",
        org, golden, rubric, TEACHER, expirationDays);
    return new Seeded(course, run, deployment, rubricFamily, goldenFamily);
  }

  @AfterEach
  void clean() {
    for (UUID org : List.of(orgA, orgB)) {
      jdbc.update("delete from llm.active_calibrations where course_id in"
          + " (select course_id from llm.course_organizations where organization_id = ?)", org);
      jdbc.update("delete from llm.institutional_calibration_profiles where organization_id = ?", org);
    }
  }

  @Test
  void expiringByTimeUsesTheExpirationDaysOfTheRunsOwnOrganization() {
    var a = seed(orgA, 1);
    var b = seed(orgB, null);

    List<UUID> expired = expirations.byTimeLimit();

    assertThat(expired).contains(a.run()).doesNotContain(b.run());
  }

  @Test
  void aModelChangeRecalibratesOnlyTheCoursesOfTheOrganizationThatOwnsTheModel() {
    var a = seed(orgA, null);
    var b = seed(orgB, null);

    recalibrations.enqueueForModelChange(a.deployment());

    assertThat(recalibrationsOf(a.course(), a.deployment())).isEqualTo(1);
    assertThat(recalibrationsOf(b.course(), a.deployment())).isZero();
  }

  /** Un modelo heredado sin key no tiene organización: sus cursos sin dueño se recalibran y los de otra no. */
  @Test
  void aLegacyModelWithoutAKeyRecalibratesOnlyTheCoursesWithoutOrganization() {
    var a = seed(orgA, null);
    UUID legacy = UUID.randomUUID();
    UUID unregistered = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities, evaluator_state) select ?, null, 'fake', '1', ?, 'provider-managed',"
        + " capabilities, 'CANDIDATE' from llm.model_deployments where id = ?", legacy, "legacy-" + legacy,
        a.deployment());
    jdbc.execute("alter table llm.calibration_runs disable trigger a_it_register_course");
    jdbc.execute("alter table llm.active_calibrations disable trigger a_it_register_course");
    jdbc.execute("alter table llm.active_calibrations disable trigger zz_require_organization_id");
    try {
      UUID run = UUID.randomUUID();
      jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
          + " model_deployment_id, state, reason, created_by_user_id, finished_at) select ?, ?, rubric_version_id,"
          + " golden_set_version_id, model_deployment_id, 'PASSED', 'MANUAL', created_by_user_id, now()"
          + " from llm.calibration_runs where id = ?", run, unregistered, a.run());
      jdbc.update("insert into llm.active_calibrations (course_id, calibration_run_id, activated_by_user_id,"
          + " activated_at) values (?, ?, ?, now())", unregistered, run, TEACHER);

      recalibrations.enqueueForModelChange(legacy);

      assertThat(recalibrationsOf(unregistered, legacy)).isEqualTo(1);
      assertThat(recalibrationsOf(a.course(), legacy)).isZero();
    } finally {
      jdbc.update("delete from llm.active_calibrations where course_id = ?", unregistered);
      jdbc.execute("alter table llm.active_calibrations enable trigger zz_require_organization_id");
      jdbc.execute("alter table llm.active_calibrations enable trigger a_it_register_course");
      jdbc.execute("alter table llm.calibration_runs enable trigger a_it_register_course");
    }
  }

  @Test
  void anotherOrganizationsActivationAnswersLikeOneThatDoesNotExist() throws Exception {
    var a = seed(orgA, null);
    var b = seed(orgB, null);

    int foreign = status(orgA, b.run());
    int missing = status(orgA, UUID.randomUUID());

    assertThat(foreign).isEqualTo(missing);
    assertThat(status(orgA, a.run())).isNotEqualTo(foreign);
  }

  private int status(UUID organization, UUID activation) throws Exception {
    return mvc.perform(asHumanAdminOf(organization, org.springframework.test.web.servlet.request
            .MockMvcRequestBuilders.post("/api/llm/admin/calibration-activations/" + activation + "/verifications")
            .header("Idempotency-Key", UUID.randomUUID().toString()).header("X-Request-Id", "it-" + activation)
            .content("{\"reason\":\"Revisión manual\"}"))).andReturn().getResponse().getStatus();
  }

  private int recalibrationsOf(UUID course, UUID deployment) {
    Integer total = jdbc.queryForObject("select count(*) from llm.calibration_runs where course_id = ?"
        + " and model_deployment_id = ? and reason = 'MODEL_CHANGED'", Integer.class, course, deployment);
    return total == null ? 0 : total;
  }
}
