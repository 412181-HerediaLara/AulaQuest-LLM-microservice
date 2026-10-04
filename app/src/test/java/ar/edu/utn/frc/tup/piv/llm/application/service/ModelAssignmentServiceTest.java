package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelCandidateRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ModelAssignmentServiceTest {
  @Test
  void legacyReplacementKeepsNonTutorAssignmentsOutsideCandidateEligibility() {
    var configs = mock(FunctionModelConfigRepository.class);
    var candidates = mock(FunctionModelCandidateRepository.class);
    var providers = mock(ProviderRegistry.class);
    var service = new ModelAssignmentService(configs, candidates, providers);
    var deploymentId = UUID.randomUUID();
    var actor = new CallerIdentity("admin-service", null, "request-1", null);

    service.replaceSingle(ModelFunction.EVALUATOR, deploymentId, actor);

    var ordered = inOrder(candidates, configs);
    ordered.verify(candidates).lock(ModelFunction.EVALUATOR);
    ordered.verify(configs).upsert(ModelFunction.EVALUATOR, deploymentId, actor);
    ordered.verify(candidates).deleteBackups(ModelFunction.EVALUATOR);
    verifyNoInteractions(providers);
  }

  @Test
  void candidateReplacementRejectsRepeatedDeploymentsBeforeLocking() {
    var fixture = fixture();
    UUID principal = UUID.randomUUID();

    assertThatThrownBy(
            () -> fixture.service().replaceCandidates(ModelFunction.TUTOR, principal,
                List.of(new ModelAssignmentService.Backup(principal, 1)), actor()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("deployment");

    verifyNoInteractions(fixture.candidates());
  }

  @Test
  void candidateReplacementRejectsPrioritiesWithGapsBeforeLocking() {
    var fixture = fixture();

    assertThatThrownBy(
            () -> fixture.service().replaceCandidates(ModelFunction.TUTOR, UUID.randomUUID(),
                List.of(new ModelAssignmentService.Backup(UUID.randomUUID(), 2)), actor()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("prioridades contiguas");

    verifyNoInteractions(fixture.candidates());
  }

  @Test
  void candidateReplacementRejectsRepeatedProvidersIgnoringCase() {
    var fixture = fixture();
    UUID principal = UUID.randomUUID();
    UUID backup = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(anyList())).thenReturn(
        List.of(deployment(principal, "Fake", "ENABLED", "ACTIVE"),
            deployment(backup, "fake", "ENABLED", "ACTIVE")));

    assertThatThrownBy(
            () -> fixture.service().replaceCandidates(ModelFunction.TUTOR, principal,
                List.of(new ModelAssignmentService.Backup(backup, 1)), actor()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("providers distintos");
  }

  @Test
  void candidateReplacementRejectsDisabledDeployments() {
    var fixture = fixture();
    UUID principal = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(anyList())).thenReturn(
        List.of(deployment(principal, "fake", "DISABLED", "ACTIVE")));

    assertThatThrownBy(
            () -> fixture.service().replaceCandidates(ModelFunction.TUTOR, principal, List.of(), actor()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("no es elegible");
  }

  @Test
  void candidateReplacementRejectsInactiveCredentials() {
    var fixture = fixture();
    UUID principal = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(anyList())).thenReturn(
        List.of(deployment(principal, "fake", "ENABLED", "DISABLED")));

    assertThatThrownBy(
            () -> fixture.service().replaceCandidates(ModelFunction.TUTOR, principal, List.of(), actor()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("no es elegible");
  }

  @Test
  void candidateReplacementRejectsProvidersThatAreNotInstalled() {
    var fixture = fixture();
    UUID principal = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(anyList())).thenReturn(
        List.of(deployment(principal, "missing", "ENABLED", "ACTIVE")));
    when(fixture.providers().required("missing")).thenThrow(
        new ProviderException("PROVIDER_NOT_INSTALLED", "missing"));

    assertThatThrownBy(
            () -> fixture.service().replaceCandidates(ModelFunction.TUTOR, principal, List.of(), actor()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("no está instalado");
  }

  @Test
  void candidateReplacementStoresBackupsInPriorityOrder() {
    var fixture = fixture();
    UUID principal = UUID.randomUUID();
    UUID firstBackup = UUID.randomUUID();
    UUID secondBackup = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(anyList())).thenReturn(
        List.of(deployment(principal, "fake", "ENABLED", "ACTIVE"),
            deployment(firstBackup, "openai", "ENABLED", "ACTIVE"),
            deployment(secondBackup, "anthropic", "ENABLED", "ACTIVE")));
    when(fixture.configs().find(ModelFunction.TUTOR)).thenReturn(
        Optional.of(new FunctionModelConfigRepository.Config(principal, false)));

    var result = fixture.service().replaceCandidates(ModelFunction.TUTOR, principal,
        List.of(new ModelAssignmentService.Backup(secondBackup, 2),
            new ModelAssignmentService.Backup(firstBackup, 1)), actor());

    var priority = ArgumentCaptor.forClass(Integer.class);
    var deployment = ArgumentCaptor.forClass(UUID.class);
    verify(fixture.candidates(), times(2)).insertBackup(
        org.mockito.ArgumentMatchers.eq(ModelFunction.TUTOR), priority.capture(), deployment.capture());
    assertThat(priority.getAllValues()).containsExactly(1, 2);
    assertThat(deployment.getAllValues()).containsExactly(firstBackup, secondBackup);
    assertThat(result.enabled()).isFalse();
    assertThat(result.backups()).containsExactly(new ModelAssignmentService.Backup(firstBackup, 1),
        new ModelAssignmentService.Backup(secondBackup, 2));
  }

  private static Fixture fixture() {
    var configs = mock(FunctionModelConfigRepository.class);
    var candidates = mock(FunctionModelCandidateRepository.class);
    var providers = mock(ProviderRegistry.class);
    return new Fixture(configs, candidates, providers,
        new ModelAssignmentService(configs, candidates, providers));
  }

  private static FunctionModelCandidateRepository.AdminDeployment deployment(
      UUID id, String provider, String deploymentState, String credentialState) {
    return new FunctionModelCandidateRepository.AdminDeployment(id, deploymentState, UUID.randomUUID(), provider,
        credentialState, provider);
  }

  private static CallerIdentity actor() {
    return new CallerIdentity("admin-service", UUID.randomUUID(), "request-1", null);
  }

  private record Fixture(
      FunctionModelConfigRepository configs,
      FunctionModelCandidateRepository candidates,
      ProviderRegistry providers,
      ModelAssignmentService service) { }
}
