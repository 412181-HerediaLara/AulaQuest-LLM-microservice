package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcProviderCapabilityAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.DeploymentCapabilityService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeploymentCapabilityRefreshWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Finds the deployment without a certified snapshot that blocks the draft-based
 * calibration, certifies it through the reconciliation worker and proves the
 * admission gate no longer rejects the run.
 */
class DeploymentCapabilityCertificationIT extends AbstractIntegrationIT {
  /** Batch wide enough to include this test's deployment despite shared rows. */
  private static final int BATCH_SIZE = 1_000;
  /** Un día de vigencia: el segundo tick no debe re-certificar lo recién escrito. */
  private static final long REFRESH_AFTER_MS = 86_400_000L;
  /** Model registered in the fake provider catalog. */
  private static final String MODEL_ID = "fake-evaluator-v1";

  @Autowired JdbcProviderCapabilityAdapter reader;
  @Autowired DeploymentCapabilityPort capabilityPort;
  @Autowired DeploymentCapabilityService certification;
  @MockitoBean CourseMembershipPort memberships;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  private UUID courseId;
  private UUID deploymentId;

  @BeforeEach
  void prepareCourseAndDeployment() {
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("TEACHER", "ACTIVE", true, true));
    when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
    courseId = UUID.randomUUID();
    deploymentId = seedUncertifiedCalibrationTarget();
  }

  @Test
  void theWorkerCertifiesTheDeploymentAndUnblocksTheDraftRun() throws Exception {
    assertThat(reader.findByDeployment(deploymentId)).isEmpty();
    JsonNode draft = createDraft();
    UUID draftId = UUID.fromString(draft.path("draft_id").asText());

    startRun(draftId, UUID.randomUUID())
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PROVIDER_LIMITS_UNAVAILABLE"))
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(
            "certificados")));
    assertThat(runsOf(draftId)).isZero();

    var outcome = worker().refreshOnce();

    assertThat(outcome.certified()).contains(deploymentId);
    assertThat(reader.findByDeployment(deploymentId)).get().satisfies(capability -> {
      assertThat(capability.contextWindowTokens()).isEqualTo(8_192L);
      assertThat(capability.tokenizerId()).isEqualTo("utf8-codepoint/4");
    });
    Object signature = capabilityField(deploymentId, "signature");

    startRun(draftId, UUID.randomUUID())
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
    assertThat(runsOf(draftId)).isZero();

    worker().refreshOnce();
    assertThat(capabilityField(deploymentId, "signature")).isEqualTo(signature);
  }

  private DeploymentCapabilityRefreshWorker worker() {
    return new DeploymentCapabilityRefreshWorker(capabilityPort, certification, BATCH_SIZE, 0,
        REFRESH_AFTER_MS, Clock.systemUTC());
  }

  private JsonNode createDraft() throws Exception {
    var actions = mvc.perform(asHumanTeacher(
            post("/api/llm/courses/" + courseId + "/calibration-drafts"), courseId)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .header("X-Request-Id", UUID.randomUUID().toString())
            .content("""
                {"baseline":"{}","selection":{"rubric_version_id":"%s",
                "golden_set_version_id":"%s"}}
                """.formatted(UUID.randomUUID(), UUID.randomUUID())))
        .andExpect(status().isCreated());
    return body(actions);
  }

  private org.springframework.test.web.servlet.ResultActions startRun(UUID draftId, UUID key)
      throws Exception {
    return mvc.perform(asHumanTeacher(
        post("/api/llm/courses/" + courseId + "/calibration-drafts/" + draftId + "/runs"),
        courseId)
        .header("Idempotency-Key", key.toString())
        .header("X-Request-Id", UUID.randomUUID().toString()));
  }

  private int runsOf(UUID draftId) {
    Integer total = jdbc.queryForObject(
        "select count(*) from llm.calibration_runs where calibration_draft_id=?",
        Integer.class, draftId);
    return total == null ? 0 : total;
  }

  private Object capabilityField(UUID id, String field) {
    return jdbc.queryForObject(
        "select capabilities->>? from llm.model_deployments where id=?", String.class, field, id);
  }

  private UUID seedUncertifiedCalibrationTarget() {
    var encrypted = crypto.encrypt("{}");
    UUID credentialId = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key, display_name,"
            + " public_configuration, encrypted_secrets, secret_nonce, secret_mask,"
            + " created_by_user_id, state) values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?,"
            + " 'ACTIVE')",
        credentialId, "capability-e2e-" + credentialId, encrypted.value(), encrypted.nonce(),
        TEACHER);
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key,"
            + " adapter_version, model_id, model_version, capabilities, evaluator_state,"
            + " calibration_target) values (?, ?, 'fake', '1', ?, 'provider-managed',"
            + " '{}'::jsonb, 'CANDIDATE', true)",
        id, credentialId, MODEL_ID);
    return id;
  }
}
