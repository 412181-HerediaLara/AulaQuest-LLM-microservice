package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.DeploymentCapabilityLimitsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** ADR-027: cada endpoint del controlador exige ADMIN y devuelve lo que pinta la maqueta. */
class ProviderCredentialAdminControllerTest {
  private static final UUID ID = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final CallerIdentity WHO = CallerIdentity.ofUser(ACTOR, "req", "tp");

  private final ProviderCredentialAdminService service = mock(ProviderCredentialAdminService.class);
  private final GoldenSetAuthorization authorization = mock(GoldenSetAuthorization.class);
  private final DeploymentCapabilityLimitsService limits = mock(DeploymentCapabilityLimitsService.class);
  private final ProviderCredentialAdminController controller =
      new ProviderCredentialAdminController(service, limits, authorization);

  @BeforeEach
  void setUp() {
    when(authorization.requirePermittedAccountOrService()).thenReturn(CallerIdentity.ofUser(ACTOR, "req", "tp"));
  }

  private static ProviderCredentialAdminService.CredentialView view(Instant rotatedAt) {
    return new ProviderCredentialAdminService.CredentialView(ID, "anthropic", "Anthropic", Map.of(), "sk-a••••7Qx2",
        "ACTIVE", Instant.parse("2026-09-03T10:00:00Z"), rotatedAt);
  }

  @Test
  void editingAndRotatingReturnTheFullCardWithModelsAndUsage() {
    UUID deployment = UUID.randomUUID();
    when(service.update(null, ID, new ProviderCredentialAdminService.CredentialEdit("Claude", null), WHO)).thenReturn(view(null));
    when(service.rotate(null, ID, Map.of("apiKey", "sk-ant-nueva"), WHO)).thenReturn(view(Instant.parse("2026-10-14T12:00:00Z")));
    when(service.models(ID)).thenReturn(List.of(new ProviderCredentialAdminService.RegisteredModel(deployment, "claude-haiku-5-5", "chat")));
    when(service.usages(ID)).thenReturn(List.of(new ProviderCredentialAdminService.Usage("TUTOR", "respaldo 1", deployment, "claude-haiku-5-5", null)));

    var edited = controller.update(ID, new ProviderCredentialAdminController.UpdateCredential("Claude", null));
    var rotated = controller.rotate(ID, new ProviderCredentialAdminController.RotateSecret(Map.of("apiKey", "sk-ant-nueva")));

    assertThat(edited.mask()).isEqualTo("sk-a••••7Qx2");
    assertThat(edited.models()).extracting(m -> m.modelId()).containsExactly("claude-haiku-5-5");
    assertThat(edited.usage()).extracting(u -> u.function() + " · " + u.role()).containsExactly("TUTOR · respaldo 1");
    assertThat(rotated.rotatedAt()).isEqualTo(Instant.parse("2026-10-14T12:00:00Z"));
  }

  @Test
  void connectionTestsReturnLatencyAndModelsWithTheirKind() {
    var result = new ProviderCredentialAdminService.ConnectionResult(321,
        List.of(new ProviderCredentialAdminService.DiscoveredModel("text-embedding-004", "Embedding", "embedding", List.of()),
            new ProviderCredentialAdminService.DiscoveredModel("openai/gpt-oss-120b", "GPT-OSS", "chat",
                List.of("tutor", "generator"))));
    when(service.testConnection("gemini", Map.of(), Map.of())).thenReturn(result);
    when(service.testConnection(null, ID)).thenReturn(result);

    var fresh = controller.testNew(new ProviderCredentialAdminController.ConnectionTestRequest("gemini", null, null));
    var stored = controller.testExisting(ID);

    assertThat(fresh.latencyMs()).isEqualTo(321);
    assertThat(fresh.models()).extracting(ProviderCredentialAdminController.DiscoveredModel::kind)
        .containsExactly("embedding", "chat");
    assertThat(fresh.models()).extracting(ProviderCredentialAdminController.DiscoveredModel::recommendedFor)
        .containsExactly(List.of(), List.of("tutor", "generator"));
    assertThat(stored).isEqualTo(fresh);
  }

  @Test
  void recommendedForIsOnlySerializedWhenTheModelIsRecommended() throws Exception {
    var json = new com.fasterxml.jackson.databind.ObjectMapper();

    var plain = json.writeValueAsString(
        new ProviderCredentialAdminController.DiscoveredModel("z-ai/glm-4.5", "GLM", "chat", List.of()));
    var recommended = json.writeValueAsString(
        new ProviderCredentialAdminController.DiscoveredModel("openai/gpt-oss-20b", "GPT-OSS", "chat",
            List.of("moderator")));

    assertThat(plain).doesNotContain("recommended_for");
    assertThat(recommended).contains("\"recommended_for\":[\"moderator\"]");
  }

  @Test
  void theRequestLimitIsReplacedByTheActorAndSerializedEvenWhenCleared() throws Exception {
    UUID deployment = UUID.randomUUID();
    when(service.replaceRequestLimit(deployment, 7000, ACTOR)).thenReturn(7000);

    var limit = controller.replaceRequestLimit(deployment, new ProviderCredentialAdminController.RequestLimit(7000));

    assertThat(limit.maxRequestTokens()).isEqualTo(7000);
    var json = new com.fasterxml.jackson.databind.ObjectMapper();
    assertThat(json.writeValueAsString(new ProviderCredentialAdminController.RequestLimit(null)))
        .isEqualTo("{\"max_request_tokens\":null}");
    assertThat(json.readValue("{\"max_request_tokens\":6500}", ProviderCredentialAdminController.RequestLimit.class)
        .maxRequestTokens()).isEqualTo(6500);
  }

  @Test
  void modelsAndStatus() {
    UUID deployment = UUID.randomUUID();
    when(service.registerModel(null, ID, "gpt-4.1-mini", null))
        .thenReturn(new ProviderCredentialAdminService.RegisteredModel(deployment, "gpt-4.1-mini", "chat"));
    when(service.status()).thenReturn(new ProviderCredentialAdminService.SecretStoreStatus("VAULT", true));

    var model = controller.registerModel(ID, new ProviderCredentialAdminController.RegisterModel("gpt-4.1-mini", null));
    controller.removeModel(deployment);
    var status = controller.status();

    assertThat(model.id()).isEqualTo(deployment);
    verify(service).removeModel(null, deployment);
    assertThat(status.store()).isEqualTo("VAULT");
    assertThat(status.reachable()).isTrue();
    verify(authorization, org.mockito.Mockito.times(3)).requirePermittedAccountOrService();
    verify(service, org.mockito.Mockito.never()).testConnection(any(UUID.class), any(UUID.class));
  }

  @Test
  void capabilityLimitsAreDeclaredByTheIdentifiedAdminAndCleared() {
    UUID deployment = UUID.randomUUID();
    var declaration = new DeploymentCapabilityLimitsService.Declaration(204_800L, "utf8-codepoint/4", "motivo suficiente");
    when(limits.declare(ID, deployment, declaration, CallerIdentity.ofUser(ACTOR, "req", "tp")))
        .thenReturn(new DeploymentCapabilityLimitsService.LimitsSnapshot(204_800L, "utf8-codepoint/4",
            "deployment-capabilities/1", "sha256:x", Instant.parse("2026-11-18T12:00:00Z"), "MANUAL", ACTOR,
            "motivo suficiente"));

    var response = controller.declareCapabilityLimits(ID, deployment,
        new ProviderCredentialAdminController.CapabilityLimitsRequest(204_800, "utf8-codepoint/4", "motivo suficiente"));
    controller.clearCapabilityLimits(ID, deployment);

    assertThat(response.contextWindowTokens()).isEqualTo(204_800L);
    assertThat(response.source()).isEqualTo("MANUAL");
    assertThat(response.declaredByUserId()).isEqualTo(ACTOR);
    verify(limits).clear(ID, deployment, CallerIdentity.ofUser(ACTOR, "req", "tp"));
  }

  @Test
  void aServiceWithoutADelegatedUserCannotDeclareLimits() {
    when(authorization.requirePermittedAccountOrService())
        .thenReturn(new CallerIdentity("backoffice-service", null, "req", "tp"));

    org.assertj.core.api.Assertions.assertThatThrownBy(() -> controller.clearCapabilityLimits(ID, UUID.randomUUID()))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class);
  }
}
