package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CandidateEligibilityServiceTest {
  @Test
  void acceptsAnUnchangedEligibleCandidate() {
    var fixture = fixture();
    var candidate = candidate();
    when(fixture.chains().readLive(candidate.deployment().id())).thenReturn(live(candidate));

    assertThat(fixture.service().isEligible(candidate)).isTrue();
  }

  @Test
  void rejectsDisabledDeployment() {
    var fixture = fixture();
    var candidate = candidate();
    when(fixture.chains().readLive(candidate.deployment().id())).thenReturn(
        new ModelCandidateChainPort.LiveCandidateState(true, "DISABLED", candidate.credentialId(), "fake",
            "model", true, "ACTIVE", "fake"));

    assertThat(fixture.service().isEligible(candidate)).isFalse();
  }

  @Test
  void rejectsInactiveCredential() {
    var fixture = fixture();
    var candidate = candidate();
    when(fixture.chains().readLive(candidate.deployment().id())).thenReturn(
        new ModelCandidateChainPort.LiveCandidateState(true, "ENABLED", candidate.credentialId(), "fake",
            "model", true, "DISABLED", "fake"));

    assertThat(fixture.service().isEligible(candidate)).isFalse();
  }

  @Test
  void rejectsProvidersThatAreNotInstalled() {
    var fixture = fixture();
    var candidate = candidate();
    when(fixture.chains().readLive(candidate.deployment().id())).thenReturn(live(candidate));
    when(fixture.providers().isInstalled("fake")).thenReturn(false);

    assertThat(fixture.service().isEligible(candidate)).isFalse();
  }

  private static Fixture fixture() {
    var chains = mock(ModelCandidateChainPort.class);
    var providers = mock(ProviderAvailabilityPort.class);
    when(providers.isInstalled(anyString())).thenReturn(true);
    return new Fixture(chains, providers, new CandidateEligibilityService(chains, providers));
  }

  private static ModelCandidateChainPort.ModelCandidate candidate() {
    return new ModelCandidateChainPort.ModelCandidate(0,
        new ModelDeploymentSummary(UUID.randomUUID(), "fake", "model", "v1", "ENABLED"), UUID.randomUUID());
  }

  private static ModelCandidateChainPort.LiveCandidateState live(
      ModelCandidateChainPort.ModelCandidate candidate) {
    return new ModelCandidateChainPort.LiveCandidateState(true, "ENABLED", candidate.credentialId(), "fake",
        "model", true, "ACTIVE", "fake");
  }

  private record Fixture(
      ModelCandidateChainPort chains,
      ProviderAvailabilityPort providers,
      CandidateEligibilityService service) { }
}
