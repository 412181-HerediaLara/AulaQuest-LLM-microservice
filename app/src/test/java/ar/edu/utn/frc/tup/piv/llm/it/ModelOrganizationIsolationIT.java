package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderInvocationGateway;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAdminRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/** Two organizations configure models on the same deployment of llm-service:
 * neither one's calls, admin screens nor fallbacks reach the other's keys. */
class ModelOrganizationIsolationIT extends AbstractIntegrationIT {
  @Autowired ModelCandidateChainPort chains;
  @Autowired OrganizationScopeContext organizations;
  @Autowired ProviderInvocationGateway gateway;
  @Autowired ProviderCredentialRepository credentials;
  @Autowired ProviderCredentialAdminRepository adminCredentials;
  @Autowired ModelDeploymentRepository deployments;

  private final UUID otherOrganization = UUID.randomUUID();
  private final UUID ownCourse = UUID.randomUUID();
  private UUID otherKey;
  private UUID otherDeployment;
  private UUID otherBackup;

  @BeforeEach
  void seedOtherOrganization() {
    ownCourse(ownCourse);
    otherKey = localKey(otherOrganization, "Otra " + UUID.randomUUID());
    otherDeployment = deployment(otherKey, "fake-tutor-other");
    otherBackup = deployment(otherKey, "fake-tutor-other-backup");
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id)"
        + " values (?, 'tutor', ?)", otherOrganization, otherDeployment);
    jdbc.update("insert into llm.function_model_backups (organization_id, function, priority, model_deployment_id)"
        + " values (?, 'tutor', 1, ?)", otherOrganization, otherBackup);
  }

  @AfterEach
  void removeOtherOrganization() {
    jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", ownCourse);
    jdbc.update("delete from llm.function_model_config where organization_id = ?", otherOrganization);
    jdbc.update("delete from llm.model_deployments where credential_id = ?", otherKey);
    jdbc.update("delete from llm.provider_credentials where id = ?", otherKey);
    jdbc.update("delete from llm.course_organizations where course_id = ?", ownCourse);
  }

  @Test
  void bothOrganizationsConfigureTheSameFunctionWithDifferentModels() {
    var own = chains.loadRuntime(ModelFunction.TUTOR);
    var other = as(otherOrganization, () -> chains.loadRuntime(ModelFunction.TUTOR));

    assertThat(deploymentsOf(own)).doesNotContain(otherDeployment, otherBackup);
    assertThat(deploymentsOf(other)).containsExactly(otherDeployment, otherBackup);
  }

  @Test
  void anOrganizationWithoutConfigurationHasNoAi() {
    assertThatThrownBy(() -> as(UUID.randomUUID(), () -> chains.loadRuntime(ModelFunction.TUTOR)))
        .isInstanceOf(FunctionModelNotAssignedException.class);
  }

  @Test
  void aCourseOverrideToAnotherOrganizationsModelIsNeverInvoked() {
    jdbc.update("insert into llm.course_function_model_config (course_cohort_id, function, model_deployment_id)"
        + " values (?, 'tutor', ?)", ownCourse, otherDeployment);
    var chain = chains.loadRuntime(ModelFunction.TUTOR, ownCourse);
    var foreign = credentials.get(chain.candidates().getFirst().credentialId()).orElseThrow();

    assertThatThrownBy(() -> gateway.material(foreign))
        .isInstanceOfSatisfying(ProviderException.class,
            refused -> assertThat(refused.code()).isEqualTo("FOREIGN_CREDENTIAL"));
    assertThat(as(otherOrganization, () -> gateway.material(foreign))).isNotNull();
  }

  @Test
  void anAdminCannotAssignAnotherOrganizationsModel() throws Exception {
    JsonNode foreign = assign(otherDeployment);
    JsonNode missing = assign(UUID.randomUUID());

    assertThat(foreign.path("status")).isEqualTo(missing.path("status"));
    assertThat(foreign.path("code")).isEqualTo(missing.path("code"));
    assertThat(jdbc.queryForObject("select model_deployment_id from llm.function_model_config"
        + " where organization_id = ? and function = 'tutor'", UUID.class, TestOrganization.ID))
        .isNotEqualTo(otherDeployment);
  }

  @Test
  void aCourseOnlyOffersTheGlobalModelsOfItsOrganization() {
    List<UUID> offered = deployments.listEnabledForCourse(ownCourse).stream()
        .map(ModelDeploymentSummary::id).toList();

    assertThat(offered).doesNotContain(otherDeployment, otherBackup);
    assertThat(as(otherOrganization, () -> deployments.listEnabledDeployments()).stream()
        .map(ModelDeploymentSummary::id).toList()).contains(otherDeployment);
  }

  @Test
  void anotherOrganizationsKeyIsNotRenamedRotatedOrDisabledById() {
    String name = jdbc.queryForObject("select display_name from llm.provider_credentials where id = ?",
        String.class, otherKey);

    assertThatThrownBy(() -> adminCredentials.updateDetails(otherKey, "Pisada", Map.of(), TEACHER))
        .isInstanceOf(RuntimeException.class);
    assertThatThrownBy(() -> credentials.disable(otherKey)).isInstanceOf(RuntimeException.class);
    assertThat(jdbc.queryForObject("select display_name || state::text from llm.provider_credentials"
        + " where id = ?", String.class, otherKey)).isEqualTo(name + "ACTIVE");
  }

  @Test
  void theUsagesOfAKeyDoNotShowAnotherOrganizationsFunctions() {
    UUID ownDeployment = fakeDeployment("tutor");
    var before = adminCredentials.usages(FAKE_CREDENTIAL);
    jdbc.update("update llm.function_model_backups set model_deployment_id = ? where organization_id = ?",
        ownDeployment, otherOrganization);

    // Otros tests dejan respaldos de curso de esta organización sobre la misma key: lo que no puede
    // cambiar es la lista por el respaldo de la otra organización.
    assertThat(adminCredentials.usages(FAKE_CREDENTIAL)).isEqualTo(before);
  }

  @Test
  void theBudgetPoliciesOfAnotherOrganizationAreNotListed() throws Exception {
    String reason = "otra " + otherOrganization;
    jdbc.update("insert into llm.gateway_budget_policies (organization_id, function_key, max_calls, max_tokens,"
        + " max_cost_usd, reason) values (?, 'TUTOR', 1, 1, 1, ?)", otherOrganization, reason);
    try {
      var body = mvc.perform(asHumanAdmin(get("/api/llm/admin/gateway/budget-policies")))
          .andReturn().getResponse();

      assertThat(body.getStatus()).isEqualTo(200);
      assertThat(body.getContentAsString()).doesNotContain(reason);
    } finally {
      jdbc.update("delete from llm.gateway_budget_policies where organization_id = ?", otherOrganization);
    }
  }

  @Test
  void theCreditsOfAnotherOrganizationsCourseAnswerLikeAMissingCourse() throws Exception {
    UUID otherCourse = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
        otherCourse, otherOrganization);
    try {
      // En test, Cursos da por propio cualquier curso sin registrar; el ajeno
      // registrado responde el mismo 404 genérico que un curso inexistente.
      assertThat(credits(otherCourse)).isEqualTo(404);
    } finally {
      jdbc.update("delete from llm.course_organizations where course_id = ?", otherCourse);
    }
  }

  @Test
  void theEvaluationTeamOfAnotherOrganizationIsNotListed() throws Exception {
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id)"
        + " values (?, 'evaluator', ?)", otherOrganization, otherDeployment);
    var own = mvc.perform(asHumanAdmin(get("/api/llm/model-assignments/evaluation-team")))
        .andReturn().getResponse();

    assertThat(own.getStatus()).as(own.getContentAsString()).isEqualTo(200);
    assertThat(own.getContentAsString()).doesNotContain("fake-tutor-other");
  }

  @Test
  void theCourseOverridesOfAnotherOrganizationAreNotListed() throws Exception {
    UUID otherCourse = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
        otherCourse, otherOrganization);
    jdbc.update("insert into llm.course_function_model_config (course_cohort_id, function, model_deployment_id)"
        + " values (?, 'tutor', ?)", otherCourse, otherDeployment);
    try {
      var body = mvc.perform(asHumanAdmin(get("/api/llm/admin/course-model-overrides")))
          .andReturn().getResponse();

      assertThat(body.getStatus()).isEqualTo(200);
      assertThat(body.getContentAsString()).doesNotContain(otherCourse.toString());
    } finally {
      jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", otherCourse);
      jdbc.update("delete from llm.course_organizations where course_id = ?", otherCourse);
    }
  }

  @Test
  void anotherOrganizationsModerationAssignmentDoesNotChangeOwnProviders() throws Exception {
    String before = moderationProviders();
    UUID classifier = jdbc.queryForObject("insert into llm.model_deployments (credential_id, provider_key,"
        + " adapter_version, model_id, model_version, capabilities, state) values (?, 'fake', '1',"
        + " 'omni-moderation-latest', 'v1', '{\"kind\":\"moderation\"}'::jsonb, 'ENABLED') returning id",
        UUID.class, otherKey);
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id)"
        + " values (?, 'social_moderation', ?)", otherOrganization, classifier);
    as(otherOrganization, () -> {
      if (moderationClassifiers != null) {
        moderationClassifiers.current();
        moderationClassifiers.refresh();
      }
      return null;
    });

    assertThat(moderationProviders()).isEqualTo(before);
  }

  @Autowired(required = false)
  ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.AssignedModerationClassifiers moderationClassifiers;

  private String moderationProviders() throws Exception {
    var response = mvc.perform(asHumanAdmin(get("/api/llm/admin/moderation/providers"))).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
    return response.getContentAsString();
  }

  private int credits(UUID course) throws Exception {
    return mvc.perform(asHumanAdmin(get("/api/llm/admin/consumption/credits"))
            .param("course_cohort_id", course.toString())
            .param("student_id", UUID.randomUUID().toString()))
        .andReturn().getResponse().getStatus();
  }

  private JsonNode assign(UUID deployment) throws Exception {
    var response = mvc.perform(asHumanAdmin(put("/api/llm/model-assignments/tutor"))
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"model_deployment_id\":\"" + deployment + "\"}"))
        .andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isGreaterThanOrEqualTo(400);
    return json.readTree(response.getContentAsString());
  }

  private <T> T as(UUID organization, Supplier<T> call) {
    try (var ignored = organizations.bindOrganization(organization)) {
      return call.get();
    }
  }

  private static List<UUID> deploymentsOf(ModelCandidateChainPort.RuntimeChain chain) {
    return chain.candidates().stream().map(candidate -> candidate.deployment().id()).toList();
  }

  private UUID localKey(UUID organization, String name) {
    var encrypted = crypto.encrypt("{}");
    return jdbc.queryForObject("insert into llm.provider_credentials (provider_key, display_name,"
        + " public_configuration, encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, scope,"
        + " organization_id) values ('fake', ?, '{}'::jsonb, ?, ?, 'fake', ?, 'GLOBAL', ?) returning id",
        UUID.class, name, encrypted.value(), encrypted.nonce(), TEACHER, organization);
  }

  private UUID deployment(UUID key, String model) {
    return jdbc.queryForObject("insert into llm.model_deployments (credential_id, provider_key, adapter_version,"
        + " model_id, model_version, capabilities, state) values (?, 'fake', '1', ?, 'v1', '{}'::jsonb,"
        + " 'ENABLED') returning id", UUID.class, key, model);
  }
}
