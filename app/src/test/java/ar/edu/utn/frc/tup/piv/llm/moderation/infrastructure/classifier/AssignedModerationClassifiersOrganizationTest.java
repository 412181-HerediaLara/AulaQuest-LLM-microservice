package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.RuntimeChain;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Each organization moderates with its own assignment, read in its own
 * organization, and never with another organization's key (M3, P1). */
class AssignedModerationClassifiersOrganizationTest {
  private final ModelCandidateChainPort chains = mock(ModelCandidateChainPort.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final ProviderSecretStorePort secrets = mock(ProviderSecretStorePort.class);
  private final OrganizationScopeContext organizations = new OrganizationScopeContext();
  private final AssignedModerationClassifiers assigned =
      new AssignedModerationClassifiers(chains, credentials, secrets, 5000, 5000, 5000);

  {
    assigned.setOrganizationScope(organizations);
  }
  private final UUID tup = UUID.randomUUID();
  private final UUID ubp = UUID.randomUUID();
  private final UUID tupKey = UUID.randomUUID();

  @Test
  void eachOrganizationReadsItsOwnAssignment() {
    key(tupKey, tup);
    when(chains.loadRuntime(ModelFunction.SOCIAL_MODERATION)).thenAnswer(call -> {
      if (organizations.organizationId().equals(Optional.of(tup))) {
        return chain(tupKey);
      }
      throw new FunctionModelNotAssignedException(ModelFunction.SOCIAL_MODERATION);
    });

    assertThat(as(tup, assigned::current)).hasValueSatisfying(list -> assertThat(list)
        .extracting(ModerationClassifierPort::providerId).containsExactly("omni-moderation"));
    assertThat(as(ubp, assigned::current)).isEmpty();
  }

  @Test
  void aKeyOfAnotherOrganizationIsNeverUsed() {
    key(tupKey, tup);
    when(chains.loadRuntime(ModelFunction.SOCIAL_MODERATION)).thenReturn(chain(tupKey));

    assertThat(as(ubp, assigned::current)).isEmpty();
  }

  @Test
  void theScheduledRefreshRereadsEachKnownOrganizationInsideIt() {
    key(tupKey, tup);
    when(chains.loadRuntime(ModelFunction.SOCIAL_MODERATION))
        .thenThrow(new FunctionModelNotAssignedException(ModelFunction.SOCIAL_MODERATION));
    assertThat(as(tup, assigned::current)).isEmpty();

    org.mockito.Mockito.doAnswer(call ->
        organizations.organizationId().equals(Optional.of(tup)) ? chain(tupKey) : chain())
        .when(chains).loadRuntime(ModelFunction.SOCIAL_MODERATION);
    assigned.refresh();

    assertThat(as(tup, assigned::current)).isPresent();
    assertThat(organizations.organizationId()).isEmpty();
  }

  private <T> T as(UUID organization, Supplier<T> call) {
    try (var ignored = organizations.bindOrganization(organization)) {
      return call.get();
    }
  }

  private static RuntimeChain chain(UUID... keys) {
    List<ModelCandidate> candidates = java.util.Arrays.stream(keys).map(key -> new ModelCandidate(0,
        new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", "omni-moderation-latest", null, "ENABLED"),
        key)).toList();
    return new RuntimeChain(ModelFunction.SOCIAL_MODERATION, true, candidates);
  }

  private void key(UUID id, UUID organization) {
    when(credentials.get(id)).thenReturn(Optional.of(new Credential(
        new ProviderCredentialPort.CredentialIdentity(id, "openai-compatible", "proveedor", organization),
        new ProviderCredentialPort.CredentialSecrets(new byte[] {1}, new byte[] {2}, "sk-...1234"),
        new ProviderCredentialPort.CredentialStatus(Map.of("baseUrl", "https://api.openai.com/v1"), "ACTIVE",
            Instant.now()))));
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", "sk-synthetic"));
  }
}
