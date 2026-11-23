package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcProviderCapabilityAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.DeploymentCapabilityService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeploymentCapabilityRefreshWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Alta manual auditada de los límites de un deployment cuyo proveedor no publica la ventana: el
 * endpoint de admin, sus errores, la auditoría, el desbloqueo del POST de la corrida de draft y el
 * comportamiento del worker de refresco ante un snapshot MANUAL.
 */
class DeploymentCapabilityManualLimitsIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/admin/provider-credentials/";
  private static final int BATCH_SIZE = 1_000;
  private static final long REFRESH_AFTER_MS = 86_400_000L;
  /** El proveedor fake no lista este modelo: no publica su ventana (como OpenCode Go). */
  private static final String UNPUBLISHED_MODEL = "opencode-go/glm-5";
  /** El proveedor fake sí publica la ventana de este modelo (8192). */
  private static final String PUBLISHED_MODEL = "fake-evaluator-v1";
  private static final String BODY = """
      {"context_window_tokens":204800,"tokenizer_id":"utf8-codepoint/4",
       "reason":"OpenCode Go no publica la ventana; fuente: ficha del modelo"}
      """;

  @Autowired JdbcProviderCapabilityAdapter reader;
  @Autowired DeploymentCapabilityPort capabilityPort;
  @Autowired DeploymentCapabilityService certification;
  @MockitoBean CourseMembershipPort memberships;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  private UUID credentialId;
  private UUID deploymentId;

  @BeforeEach
  void seed() {
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("TEACHER", "ACTIVE", true, true));
    when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
    credentialId = seedCredential(TestOrganization.ID);
    deploymentId = seedDeployment(credentialId, UNPUBLISHED_MODEL, false);
  }

  @Test
  void declaresTheLimitsAndWritesTheCertifiedSnapshotWithItsProvenance() throws Exception {
    assertThat(reader.findByDeployment(deploymentId)).isEmpty();

    mvc.perform(asHumanAdmin(put(path()).content(BODY)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.context_window_tokens").value(204800))
        .andExpect(jsonPath("$.tokenizer_id").value("utf8-codepoint/4"))
        .andExpect(jsonPath("$.snapshot_version").value("deployment-capabilities/1"))
        .andExpect(jsonPath("$.source").value("MANUAL"))
        .andExpect(jsonPath("$.declared_by_user_id").value(TEACHER.toString()))
        .andExpect(jsonPath("$.signature").value(org.hamcrest.Matchers.startsWith("sha256:")));

    assertThat(reader.findByDeployment(deploymentId)).get().satisfies(capability -> {
      assertThat(capability.contextWindowTokens()).isEqualTo(204_800L);
      assertThat(capability.tokenizerId()).isEqualTo("utf8-codepoint/4");
    });
    assertThat(field(deploymentId, "source")).isEqualTo("MANUAL");
    assertThat(field(deploymentId, "kind")).isEqualTo("chat");
    assertThat(field(deploymentId, "declared_by_user_id")).isEqualTo(TEACHER.toString());
    assertThat(auditCount("DEPLOYMENT_LIMITS_DECLARED")).isEqualTo(1);
  }

  @Test
  void afterTheManualDeclarationTheDraftRunNoLongerAnswersProviderLimitsUnavailable()
      throws Exception {
    UUID courseId = UUID.randomUUID();
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
    jdbc.update("update llm.model_deployments set calibration_target=true where id=?", deploymentId);
    UUID draftId = UUID.fromString(body(mvc.perform(asHumanTeacher(
            post("/api/llm/courses/" + courseId + "/calibration-drafts"), courseId)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .header("X-Request-Id", UUID.randomUUID().toString())
            .content("""
                {"baseline":"{}","selection":{"rubric_version_id":"%s",
                "golden_set_version_id":"%s"}}
                """.formatted(UUID.randomUUID(), UUID.randomUUID())))
        .andExpect(status().isCreated())).path("draft_id").asText());

    startRun(courseId, draftId).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PROVIDER_LIMITS_UNAVAILABLE"));

    mvc.perform(asHumanAdmin(put(path()).content(BODY))).andExpect(status().isOk());

    startRun(courseId, draftId).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
  }

  @Test
  void rejectsInvalidBodiesWithProblemDetail() throws Exception {
    String[] invalid = {
        "{}",
        "{\"context_window_tokens\":1023,\"tokenizer_id\":\"utf8-codepoint/4\",\"reason\":\"motivo suficiente\"}",
        "{\"context_window_tokens\":10000001,\"tokenizer_id\":\"utf8-codepoint/4\",\"reason\":\"motivo suficiente\"}",
        "{\"context_window_tokens\":204800,\"tokenizer_id\":\"made-up\",\"reason\":\"motivo suficiente\"}",
        "{\"context_window_tokens\":204800,\"tokenizer_id\":\"utf8-codepoint/4\",\"reason\":\"corto\"}",
        "{\"context_window_tokens\":204800,\"tokenizer_id\":\"utf8-codepoint/4\",\"reason\":\"          \"}",
        "{\"context_window_tokens\":204800,\"tokenizer_id\":\"utf8-codepoint/4\",\"reason\":\""
            + "x".repeat(501) + "\"}"};
    for (String body : invalid) {
      mvc.perform(asHumanAdmin(put(path()).content(body)))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.status").value(400));
    }
    assertThat(reader.findByDeployment(deploymentId)).isEmpty();
    assertThat(auditCount("DEPLOYMENT_LIMITS_DECLARED")).isZero();
  }

  @Test
  void aNonAdminIsForbidden() throws Exception {
    mvc.perform(humanTeacher(put(path()).content(BODY))).andExpect(status().isForbidden());
    mvc.perform(humanTeacher(delete(path()))).andExpect(status().isForbidden());
    assertThat(reader.findByDeployment(deploymentId)).isEmpty();
  }

  @Test
  void aDeploymentOfAnotherOrganizationOrAMissingOneIsNotFound() throws Exception {
    UUID otherOrganization = UUID.randomUUID();
    mvc.perform(asHumanAdminOf(otherOrganization, put(path()).content(BODY)))
        .andExpect(status().isNotFound());
    mvc.perform(asHumanAdmin(put(BASE + credentialId + "/deployments/" + UUID.randomUUID()
        + "/capability-limits").content(BODY))).andExpect(status().isNotFound());
    mvc.perform(asHumanAdmin(put(BASE + UUID.randomUUID() + "/deployments/" + deploymentId
        + "/capability-limits").content(BODY))).andExpect(status().isNotFound());
    // Un modelo de otra credencial de la misma organización tampoco se alcanza por esta.
    UUID sibling = seedCredential(TestOrganization.ID);
    mvc.perform(asHumanAdmin(put(BASE + sibling + "/deployments/" + deploymentId
        + "/capability-limits").content(BODY))).andExpect(status().isNotFound());
    mvc.perform(asHumanAdminOf(otherOrganization, delete(path()))).andExpect(status().isNotFound());
    assertThat(reader.findByDeployment(deploymentId)).isEmpty();
  }

  @Test
  void archivedCandidateStillAssignedToAFunctionCanHaveLimitsManaged() throws Exception {
    UUID organization = UUID.randomUUID();
    UUID credential = seedCredential(organization);
    UUID deployment = seedDeployment(credential, UNPUBLISHED_MODEL, false);
    String path = BASE + credential + "/deployments/" + deployment + "/capability-limits";
    jdbc.update("update llm.model_deployments set candidate_archived_at=now() where id=?", deployment);

    mvc.perform(asHumanAdminOf(organization, put(path).content(BODY))).andExpect(status().isNotFound());
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled)"
        + " values (?, 'calibration_copilot', ?, true)", organization, deployment);

    mvc.perform(asHumanAdminOf(organization, put(path).content(BODY)))
        .andExpect(status().isOk()).andExpect(jsonPath("$.source").value("MANUAL"));
    assertThat(reader.findByDeployment(deployment)).isPresent();
    mvc.perform(asHumanAdminOf(organization, delete(path))).andExpect(status().isNoContent());
    assertThat(reader.findByDeployment(deployment)).isEmpty();
  }

  @Test
  void conflictsWhenTheProviderAlreadyPublishesTheWindow() throws Exception {
    UUID published = seedDeployment(credentialId, PUBLISHED_MODEL, false);

    mvc.perform(asHumanAdmin(put(BASE + credentialId + "/deployments/" + published
        + "/capability-limits").content(BODY)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PROVIDER_LIMITS_PUBLISHED"));

    assertThat(field(published, "context_window_tokens")).isNull();
  }

  @Test
  void conflictsWhenTheStoredSnapshotWasCertifiedByTheProvider() throws Exception {
    certification.certifyAll(java.util.List.of(
        new DeploymentCapabilityPort.DeploymentRef(deploymentId, "fake", PUBLISHED_MODEL,
            "provider-managed", credentialId)));
    assertThat(field(deploymentId, "source")).isEqualTo("PROVIDER");

    mvc.perform(asHumanAdmin(put(path()).content(BODY))).andExpect(status().isConflict());
    mvc.perform(asHumanAdmin(delete(path()))).andExpect(status().isConflict());
    assertThat(field(deploymentId, "source")).isEqualTo("PROVIDER");
  }

  @Test
  void deleteReturnsTheDeploymentToUncertifiedAndAuditsIt() throws Exception {
    mvc.perform(asHumanAdmin(put(path()).content(BODY))).andExpect(status().isOk());

    mvc.perform(asHumanAdmin(delete(path()))).andExpect(status().isNoContent());

    assertThat(reader.findByDeployment(deploymentId)).isEmpty();
    for (String key : new String[] {"context_window_tokens", "tokenizer_id", "signature", "source",
        "declared_by_user_id", "reason", "observed_at", "snapshot_version"}) {
      assertThat(field(deploymentId, key)).as(key).isNull();
    }
    assertThat(field(deploymentId, "kind")).isEqualTo("chat");
    assertThat(auditCount("DEPLOYMENT_LIMITS_CLEARED")).isEqualTo(1);
    // Idempotente: sin snapshot no hay nada que quitar ni auditar.
    mvc.perform(asHumanAdmin(delete(path()))).andExpect(status().isNoContent());
    assertThat(auditCount("DEPLOYMENT_LIMITS_CLEARED")).isEqualTo(1);
  }

  @Test
  void theCredentialCardsExposeWhetherLimitsAreCertifiedAndTheirSource() throws Exception {
    assertThat(listed(deploymentId).path("limits_certified").asBoolean()).isFalse();
    assertThat(listed(deploymentId).path("limits_source").asText(null)).isNull();

    mvc.perform(asHumanAdmin(put(path()).content(BODY))).andExpect(status().isOk());
    assertThat(listed(deploymentId).path("limits_certified").asBoolean()).isTrue();
    assertThat(listed(deploymentId).path("limits_source").asText()).isEqualTo("MANUAL");

    UUID provider = seedDeployment(credentialId, PUBLISHED_MODEL, false);
    certification.certifyAll(java.util.List.of(
        new DeploymentCapabilityPort.DeploymentRef(provider, "fake", PUBLISHED_MODEL,
            "provider-managed", credentialId)));
    assertThat(listed(provider).path("limits_certified").asBoolean()).isTrue();
    assertThat(listed(provider).path("limits_source").asText()).isEqualTo("PROVIDER");

    mvc.perform(asHumanAdmin(delete(path()))).andExpect(status().isNoContent());
    assertThat(listed(deploymentId).path("limits_certified").asBoolean()).isFalse();
  }

  @Test
  void theWorkerKeepsAStaleManualSnapshotWhileTheProviderStillDoesNotPublishTheWindow()
      throws Exception {
    mvc.perform(asHumanAdmin(put(path()).content(BODY))).andExpect(status().isOk());
    makeSnapshotStale(deploymentId);

    var outcome = worker().refreshOnce();

    assertThat(outcome.skipped()).contains(deploymentId);
    assertThat(field(deploymentId, "source")).isEqualTo("MANUAL");
    assertThat(field(deploymentId, "context_window_tokens")).isEqualTo("204800");
    assertThat(reader.findByDeployment(deploymentId)).isPresent();
  }

  @Test
  void theProviderValueReplacesTheManualOneOnceItPublishesTheWindowAndLeavesAuditTrail()
      throws Exception {
    UUID published = seedDeployment(credentialId, PUBLISHED_MODEL, false);
    jdbc.update("update llm.model_deployments set capabilities = capabilities || ?::jsonb where id=?",
        "{\"context_window_tokens\":204800,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:old\","
            + "\"observed_at\":\"2026-01-01T00:00:00Z\",\"source\":\"MANUAL\","
            + "\"declared_by_user_id\":\"" + TEACHER + "\",\"reason\":\"alta manual previa\"}",
        published);

    var outcome = worker().refreshOnce();

    assertThat(outcome.certified()).contains(published);
    assertThat(field(published, "source")).isEqualTo("PROVIDER");
    assertThat(field(published, "context_window_tokens")).isEqualTo("8192");
    assertThat(field(published, "declared_by_user_id")).isNull();
    assertThat(field(published, "reason")).isNull();
    assertThat(field(published, "kind")).isEqualTo("chat");
    assertThat(jdbc.queryForObject("select count(*) from llm.audit_events where resource_id=?"
        + " and action='DEPLOYMENT_LIMITS_REPLACED_BY_PROVIDER'", Integer.class, published))
        .isEqualTo(1);
  }

  private String path() {
    return BASE + credentialId + "/deployments/" + deploymentId + "/capability-limits";
  }

  private DeploymentCapabilityRefreshWorker worker() {
    return new DeploymentCapabilityRefreshWorker(capabilityPort, certification, BATCH_SIZE, 0,
        REFRESH_AFTER_MS, Clock.systemUTC());
  }

  private ResultActions startRun(UUID courseId, UUID draftId) throws Exception {
    return mvc.perform(asHumanTeacher(
        post("/api/llm/courses/" + courseId + "/calibration-drafts/" + draftId + "/runs"),
        courseId)
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .header("X-Request-Id", UUID.randomUUID().toString()));
  }

  private JsonNode listed(UUID id) throws Exception {
    JsonNode page = body(mvc.perform(asHumanAdmin(get("/api/llm/admin/provider-credentials")))
        .andExpect(status().isOk()));
    for (JsonNode card : page.path("items")) {
      for (JsonNode model : card.path("models")) {
        if (id.toString().equals(model.path("id").asText())) {
          return model;
        }
      }
    }
    throw new AssertionError("El modelo no figura en las tarjetas: " + id);
  }

  private void makeSnapshotStale(UUID id) {
    jdbc.update("update llm.model_deployments set capabilities = jsonb_set(capabilities,"
        + " '{observed_at}', '\"2026-01-01T00:00:00Z\"') where id=?", id);
  }

  private int auditCount(String action) {
    Integer total = jdbc.queryForObject("select count(*) from llm.audit_events"
        + " where resource_id=? and action=?", Integer.class, deploymentId, action);
    return total == null ? 0 : total;
  }

  private String field(UUID id, String key) {
    return jdbc.queryForObject("select capabilities->>? from llm.model_deployments where id=?",
        String.class, key, id);
  }

  private UUID seedCredential(UUID organization) {
    var encrypted = crypto.encrypt("{}");
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key,"
            + " display_name, public_configuration, encrypted_secrets, secret_nonce, secret_mask,"
            + " created_by_user_id, state) values (?, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?,"
            + " 'ACTIVE')",
        organization, id, "manual-limits-" + id, encrypted.value(), encrypted.nonce(), TEACHER);
    return id;
  }

  private UUID seedDeployment(UUID credential, String modelId, boolean calibrationTarget) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key,"
            + " adapter_version, model_id, model_version, capabilities, evaluator_state,"
            + " calibration_target) values (?, ?, 'fake', '1', ?, 'provider-managed',"
            + " '{\"kind\":\"chat\"}'::jsonb, 'CANDIDATE', ?)",
        id, credential, modelId, calibrationTarget);
    return id;
  }
}
