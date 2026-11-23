package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** CODE_AGENT tiene asignación global y por curso propias, sin herencia del Tutor (V235). */
@Transactional
class CodeAgentAssignmentIT extends AbstractIntegrationIT {
  private static final UUID ADMIN = UUID.randomUUID();
  private static final String GLOBAL = "/api/llm/model-assignments/code_agent/candidates";
  private static final String UNVERIFIED = "LLM_DEPLOYMENT_TOOL_CALLING_UNVERIFIED";

  @org.springframework.beans.factory.annotation.Autowired
  private ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository deployments;

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "user").header("X-User-Id", ADMIN.toString())
        .header("X-User-Roles", "ADMIN").contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode call(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(admin(request)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    return json.readTree(response.getContentAsString());
  }

  /** Credencial y modelo propios para que la cadena use proveedores distintos. */
  private UUID deployment(String suffix) {
    UUID credential = UUID.nameUUIDFromBytes(("code-agent-it-cred-" + suffix).getBytes());
    UUID deployment = UUID.nameUUIDFromBytes(("code-agent-it-dep-" + suffix).getBytes());
    var encrypted = crypto.encrypt("{}");
    jdbc.update("insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
        + " encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state, organization_id)"
        + " values (?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?, 'ACTIVE', ?)", credential, "fake " + suffix,
        encrypted.value(), encrypted.nonce(), TEACHER, TestOrganization.ID);
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities, evaluator_state, state) values (?, ?, 'fake', '1', ?, 'v1', '{}'::jsonb,"
        + " 'CANDIDATE', 'ENABLED')", deployment, credential, "fake-code-agent-" + suffix);
    return deployment;
  }

  /** Same seal the verify-tool-calling endpoint leaves after a successful probe. */
  private UUID verified(UUID deployment) {
    assertThat(deployments.markVerified(deployment, deployments.fingerprint(deployment))).isTrue();
    return deployment;
  }

  private JsonNode assignChain(String chain, int status) throws Exception {
    return call(put(GLOBAL).header("Idempotency-Key", UUID.randomUUID().toString()).content(chain), status);
  }

  private String chain(UUID principal, UUID... backups) {
    var items = new StringBuilder();
    for (int i = 0; i < backups.length; i++) {
      items.append(i == 0 ? "" : ",").append("{\"model_deployment_id\":\"").append(backups[i])
          .append("\",\"priority\":").append(i + 1).append('}');
    }
    return "{\"principal_model_deployment_id\":\"" + principal + "\",\"backups\":[" + items + "]}";
  }

  @Test
  void bothCheckConstraintsAcceptCodeAgent() {
    UUID model = fakeDeployment("tutor");
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
        + " updated_at) values (?, 'code_agent', ?, true, now())", TestOrganization.ID, model);
    jdbc.update("insert into llm.course_function_model_config (course_cohort_id, function,"
        + " model_deployment_id) values (?, 'code_agent', ?)", UUID.randomUUID(), model);
  }

  @Test
  void withoutARowCandidatesIsNotFoundEvenIfTheTutorHasAChain() throws Exception {
    seedFakeFunctionAssignment("tutor", "fake-tutor-v1");
    jdbc.update("delete from llm.function_model_config where function='code_agent'");

    var error = call(get(GLOBAL), 404);

    assertThat(error.toString()).contains("LLM_MODEL_NOT_ASSIGNED");
  }

  @Test
  void theAdminAssignsAChainWithTwoBackupsAndTheSameCredentialIsRejected() throws Exception {
    UUID principal = verified(deployment("p"));
    UUID first = verified(deployment("b1"));
    UUID second = verified(deployment("b2"));

    call(put(GLOBAL).header("Idempotency-Key", UUID.randomUUID().toString())
        .content(chain(principal, first, second)), 200);

    var read = call(get(GLOBAL), 200);
    assertThat(read.get("principal_model_deployment_id").asText()).isEqualTo(principal.toString());
    assertThat(read.get("backups")).hasSize(2);

    call(put(GLOBAL).header("Idempotency-Key", UUID.randomUUID().toString())
        .content(chain(fakeDeployment("tutor"), fakeDeployment("evaluator"))), 422);
  }

  @Test
  void anUnverifiedPrincipalIsRejectedAndTheStoredAssignmentDoesNotChange() throws Exception {
    UUID stored = verified(deployment("stored"));
    assignChain(chain(stored), 200);
    UUID unverified = deployment("unverified-principal");

    var error = assignChain(chain(unverified), 409);

    assertThat(error.toString()).contains(UNVERIFIED).contains("CODE_AGENT").contains(unverified.toString());
    assertThat(call(get(GLOBAL), 200).get("principal_model_deployment_id").asText()).isEqualTo(stored.toString());
  }

  @Test
  void anUnverifiedBackupIsRejectedAndTheStoredAssignmentDoesNotChange() throws Exception {
    UUID stored = verified(deployment("stored-b"));
    UUID storedBackup = verified(deployment("stored-backup"));
    assignChain(chain(stored, storedBackup), 200);
    UUID principal = verified(deployment("new-principal"));
    UUID unverifiedBackup = deployment("unverified-backup");

    var error = assignChain(chain(principal, unverifiedBackup), 409);

    assertThat(error.toString()).contains(UNVERIFIED).contains(unverifiedBackup.toString())
        .doesNotContain(principal.toString());
    var read = call(get(GLOBAL), 200);
    assertThat(read.get("principal_model_deployment_id").asText()).isEqualTo(stored.toString());
    assertThat(read.get("backups")).hasSize(1);
    assertThat(read.get("backups").get(0).get("model_deployment_id").asText()).isEqualTo(storedBackup.toString());
  }

  @Test
  void aSealIsLostWhenTheCredentialConfigurationChangesAfterTheProbe() throws Exception {
    UUID model = verified(deployment("moved"));
    jdbc.update("update llm.provider_credentials set public_configuration = '{\"base_url\":\"https://other.example\"}'"
        + "::jsonb where id = (select credential_id from llm.model_deployments where id = ?)", model);

    assertThat(assignChain(chain(model), 409).toString()).contains(UNVERIFIED);
  }

  @Test
  void aConfigurationSavedWhileTheProbeRanIsNeverSealed() {
    UUID model = deployment("racing");
    String probed = deployments.fingerprint(model);
    jdbc.update("update llm.provider_credentials set public_configuration = '{\"base_url\":\"https://b.example\"}'"
        + "::jsonb where id = (select credential_id from llm.model_deployments where id = ?)", model);

    assertThat(deployments.markVerified(model, probed)).isFalse();
    assertThat(deployments.unverified(java.util.List.of(model))).containsExactly(model);
    assertThat(deployments.markVerified(model, deployments.fingerprint(model))).isTrue();
  }

  @Test
  void aCourseCannotAssignAnUnverifiedModelToCodeAgent() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course;
    String key = call(post(base + "/provider-credentials").content(
        "{\"provider_key\":\"fake\",\"display_name\":\"Fake del curso\",\"configuration\":{},\"secrets\":{}}"), 200)
        .get("id").asText();
    String own = call(post(base + "/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"fake-evaluator-v1\"}"), 200).get("id").asText();

    var error = call(put(base + "/model-assignments/code_agent")
        .content("{\"principal_model_deployment_id\":\"" + own + "\"}"), 409);

    assertThat(error.toString()).contains(UNVERIFIED).contains(own);
  }

  @Test
  void aCourseAssignsReadsAndResetsCodeAgent() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course;
    String key = call(post(base + "/provider-credentials").content(
        "{\"provider_key\":\"fake\",\"display_name\":\"Fake del curso\",\"configuration\":{},\"secrets\":{}}"), 200)
        .get("id").asText();
    String own = call(post(base + "/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"fake-evaluator-v1\"}"), 200).get("id").asText();
    verified(UUID.fromString(own));

    var assigned = call(put(base + "/model-assignments/code_agent")
        .content("{\"principal_model_deployment_id\":\"" + own + "\"}"), 200);

    assertThat(assigned.get("source").asText()).isEqualTo("COURSE");
    assertThat(call(get(base + "/model-assignments"), 200).get("items").toString()).contains("CODE_AGENT");
    assertThat(call(delete(base + "/model-assignments/code_agent"), 200).get("source").asText())
        .isEqualTo("GLOBAL");
  }

  @Test
  void theBudgetPolicyOfCodeAgentIsSavedListedAndShownInTheUsage() throws Exception {
    call(put("/api/llm/admin/gateway/budget-policies/CODE_AGENT")
        .header("X-Request-Id", UUID.randomUUID().toString())
        .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
        .content("{\"max_calls\":10,\"max_tokens\":1000,\"max_cost_usd\":1,\"reason\":\"Prueba de integración\"}"),
        200);

    assertThat(call(get("/api/llm/admin/gateway/budget-policies"), 200).toString()).contains("CODE_AGENT");
    var usage = mvc.perform(get("/api/llm/admin/gateway/usage").header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service").header("X-Service-Scopes", "llm.golden-set.manage")
        .header("X-Delegated-User", ADMIN.toString()).header("X-Actor-Id", ADMIN.toString())
        .header("X-User-Roles", "ADMIN")).andReturn().getResponse();
    assertThat(usage.getStatus()).as(usage.getContentAsString()).isEqualTo(200);
    assertThat(usage.getContentAsString()).contains("CODE_AGENT");
  }
}
