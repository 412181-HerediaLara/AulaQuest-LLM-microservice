package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelAssignmentCandidatePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

class ModelAssignmentServiceTest {
  @Test
  void legacyReplacementKeepsNonTutorAssignmentsOutsideCandidateEligibility() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var candidates = mock(ModelAssignmentCandidatePort.class);
    var chains = mock(ModelCandidateChainPort.class);
    var providers = mock(ProviderAvailabilityPort.class);
    var service = new ModelAssignmentService(configs, candidates, chains, providers);
    var deploymentId = UUID.randomUUID();
    var actor = new CallerIdentity("admin-service", null, "request-1", null);
    when(candidates.lockDeployments(List.of(deploymentId)))
        .thenReturn(List.of(deployment(deploymentId, "fake", "ENABLED", "ACTIVE")));

    service.replaceSingle(ModelFunction.EVALUATOR, deploymentId, actor);

    var ordered = inOrder(candidates, configs);
    ordered.verify(candidates).lock(ModelFunction.EVALUATOR);
    ordered.verify(configs).upsert(ModelFunction.EVALUATOR, deploymentId, actor);
    ordered.verify(candidates).deleteBackups(ModelFunction.EVALUATOR);
    verifyNoInteractions(providers);
  }

  @Test
  void aModelThatDoesNotExistIsAValidationErrorNotAnOutage() {
    // HU 10087: antes fallaba la clave foránea al guardar y respondía 503.
    var fixture = fixture();
    UUID missing = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(List.of(missing))).thenReturn(List.of());

    assertThatThrownBy(() -> fixture.service().replaceSingle(ModelFunction.MODERATOR, missing, actor()))
        .isInstanceOf(CodedException.class)
        .hasMessage("El modelo no existe")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_NOT_FOUND",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("deploymentId", missing)));
  }

  @Test
  void aCourseKeyModelCannotReplaceTheGlobalAssignment() {
    var fixture = fixture();
    UUID courseModel = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(List.of(courseModel))).thenReturn(
        List.of(courseDeployment(courseModel)));

    assertThatThrownBy(() -> fixture.service().replaceSingle(ModelFunction.MODERATOR, courseModel, actor()))
        .isInstanceOf(CodedException.class)
        .hasMessage("Un modelo de la clave de un curso no se puede asignar globalmente")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_FOREIGN_SCOPE",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("deploymentId", courseModel)));
  }

  @Test
  void aCourseKeyModelCannotJoinTheGlobalTutorChain() {
    var fixture = fixture();
    UUID courseModel = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(anyList())).thenReturn(List.of(courseDeployment(courseModel)));

    assertThatThrownBy(
            () -> fixture.service().replaceCandidates(ModelFunction.TUTOR, courseModel, List.of(), actor()))
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_FOREIGN_SCOPE",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("deploymentId", courseModel)));
  }

  @Test
  void aMissingCandidateInTheChainIsReportedById() {
    var fixture = fixture();
    UUID principal = UUID.randomUUID();
    UUID missing = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(anyList())).thenReturn(
        List.of(deployment(principal, "fake", "ENABLED", "ACTIVE")));

    assertThatThrownBy(() -> fixture.service().replaceCandidates(ModelFunction.TUTOR, principal,
            List.of(new ModelAssignmentService.Backup(missing, 1)), actor()))
        .hasMessage("El deployment no existe")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_NOT_FOUND",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("deploymentId", missing)));
  }

  @Test
  void onlyTheTutorAcceptsACandidateChain() {
    var fixture = fixture();

    assertThatThrownBy(() -> fixture.service().replaceCandidates(
            ModelFunction.EVALUATOR, UUID.randomUUID(), List.of(), actor()))
        .hasMessage("La cadena de candidatos solo está disponible para TUTOR")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_BACKUPS_TUTOR_ONLY",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "EVALUATOR")));
    verifyNoInteractions(fixture.candidates());
  }

  @Test
  void aChainWithoutBackupsListOrWithTooManyBackupsHasAnInvalidSize() {
    var fixture = fixture();
    var tooMany = List.of(new ModelAssignmentService.Backup(UUID.randomUUID(), 1),
        new ModelAssignmentService.Backup(UUID.randomUUID(), 2),
        new ModelAssignmentService.Backup(UUID.randomUUID(), 3));

    assertThatThrownBy(() -> fixture.service().replaceCandidates(
            ModelFunction.TUTOR, UUID.randomUUID(), null, actor()))
        .hasMessage("La cadena debe tener entre uno y tres candidatos")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_SIZE_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("min", 1, "max", 3)));
    assertThatThrownBy(() -> fixture.service().replaceCandidates(
            ModelFunction.TUTOR, UUID.randomUUID(), tooMany, actor()))
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_SIZE_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("min", 1, "max", 3)));
    verifyNoInteractions(fixture.candidates());
  }

  @Test
  void candidateReplacementRejectsRepeatedDeploymentsBeforeLocking() {
    var fixture = fixture();
    UUID principal = UUID.randomUUID();

    assertThatThrownBy(
            () -> fixture.service().replaceCandidates(ModelFunction.TUTOR, principal,
                List.of(new ModelAssignmentService.Backup(principal, 1)), actor()))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("deployment")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_PRIORITIES_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY));

    verifyNoInteractions(fixture.candidates());
  }

  @Test
  void candidateReplacementRejectsPrioritiesWithGapsBeforeLocking() {
    var fixture = fixture();

    assertThatThrownBy(
            () -> fixture.service().replaceCandidates(ModelFunction.TUTOR, UUID.randomUUID(),
                List.of(new ModelAssignmentService.Backup(UUID.randomUUID(), 2)), actor()))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("prioridades contiguas")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_PRIORITIES_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY));

    verifyNoInteractions(fixture.candidates());
  }

  @Test
  void candidateReplacementAcceptsTwoProvidersThatShareTheProtocol() {
    // ADR-027: Groq y OpenRouter usan el mismo protocolo pero son proveedores configurados distintos.
    var fixture = fixture();
    UUID principal = UUID.randomUUID();
    UUID backup = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(anyList())).thenReturn(
        List.of(deployment(principal, "openai-compatible", "ENABLED", "ACTIVE"),
            deployment(backup, "OpenAI-Compatible", "ENABLED", "ACTIVE")));

    var result = fixture.service().replaceCandidates(ModelFunction.TUTOR, principal,
        List.of(new ModelAssignmentService.Backup(backup, 1)), actor());

    assertThat(result.principalModelDeploymentId()).isEqualTo(principal);
    verify(fixture.candidates()).insertBackup(ModelFunction.TUTOR, 1, backup);
  }

  @Test
  void candidateReplacementRejectsTwoModelsOfTheSameConfiguredProvider() {
    var fixture = fixture();
    UUID principal = UUID.randomUUID();
    UUID backup = UUID.randomUUID();
    UUID credential = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(anyList())).thenReturn(
        List.of(deployment(principal, credential, "Fake", "ENABLED", "ACTIVE"),
            deployment(backup, credential, "fake", "ENABLED", "ACTIVE")));

    assertThatThrownBy(
            () -> fixture.service().replaceCandidates(ModelFunction.TUTOR, principal,
                List.of(new ModelAssignmentService.Backup(backup, 1)), actor()))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("providers distintos")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_PROVIDERS_NOT_DISTINCT",
            HttpStatus.UNPROCESSABLE_ENTITY));
  }

  @Test
  void candidateReplacementRejectsDisabledDeployments() {
    var fixture = fixture();
    UUID principal = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(anyList())).thenReturn(
        List.of(deployment(principal, "fake", "DISABLED", "ACTIVE")));

    assertThatThrownBy(
            () -> fixture.service().replaceCandidates(ModelFunction.TUTOR, principal, List.of(), actor()))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("no es elegible")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_DISABLED",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("deploymentId", principal)));
  }

  @Test
  void candidateReplacementRejectsInactiveCredentials() {
    var fixture = fixture();
    UUID principal = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(anyList())).thenReturn(
        List.of(deployment(principal, "fake", "ENABLED", "DISABLED")));

    assertThatThrownBy(
            () -> fixture.service().replaceCandidates(ModelFunction.TUTOR, principal, List.of(), actor()))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("no es elegible")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_DISABLED",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("deploymentId", principal)));
  }

  @Test
  void candidateReplacementRejectsProvidersThatAreNotInstalled() {
    var fixture = fixture();
    UUID principal = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(anyList())).thenReturn(
        List.of(deployment(principal, "missing", "ENABLED", "ACTIVE")));
    when(fixture.providers().isInstalled("missing")).thenReturn(false);

    assertThatThrownBy(
            () -> fixture.service().replaceCandidates(ModelFunction.TUTOR, principal, List.of(), actor()))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("no está instalado")
        .satisfies(error -> assertCoded(error, "LLM_PROVIDER_NOT_INSTALLED",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("providerKey", "missing")));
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
    when(fixture.configs().enabled(ModelFunction.TUTOR)).thenReturn(false);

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
    var configs = mock(FunctionModelAssignmentPort.class);
    var candidates = mock(ModelAssignmentCandidatePort.class);
    var chains = mock(ModelCandidateChainPort.class);
    var providers = mock(ProviderAvailabilityPort.class);
    when(providers.isInstalled(anyString())).thenReturn(true);
    return new Fixture(configs, candidates, chains, providers,
        new ModelAssignmentService(configs, candidates, chains, providers));
  }

  private static ModelAssignmentCandidatePort.AdminDeployment deployment(
      UUID id, String provider, String deploymentState, String credentialState) {
    return deployment(id, UUID.randomUUID(), provider, deploymentState, credentialState);
  }

  private static ModelAssignmentCandidatePort.AdminDeployment deployment(
      UUID id, UUID credential, String provider, String deploymentState, String credentialState) {
    return new ModelAssignmentCandidatePort.AdminDeployment(id, deploymentState, credential, provider,
        credentialState, provider, null);
  }

  private static ModelAssignmentCandidatePort.AdminDeployment courseDeployment(UUID id) {
    return new ModelAssignmentCandidatePort.AdminDeployment(id, "ENABLED", UUID.randomUUID(), "fake", "ACTIVE",
        "fake", UUID.randomUUID());
  }

  private static CallerIdentity actor() {
    return new CallerIdentity("admin-service", UUID.randomUUID(), "request-1", null);
  }

  private record Fixture(
      FunctionModelAssignmentPort configs,
      ModelAssignmentCandidatePort candidates,
      ModelCandidateChainPort chains,
      ProviderAvailabilityPort providers,
      ModelAssignmentService service) { }
}
