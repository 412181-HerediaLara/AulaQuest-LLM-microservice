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
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelAssignmentPersistenceException;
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
import org.springframework.jdbc.CannotGetJdbcConnectionException;

class ModelAssignmentServiceTest {
  @Test
  void anUnassignedFunctionLoadsAsEmptyInsteadOfAStorageFailure() {
    var fixture = fixture();
    when(fixture.chains().loadRuntime(ModelFunction.AUTHORING))
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException(
            ModelFunction.AUTHORING));

    assertThat(fixture.service().load(ModelFunction.AUTHORING)).isEmpty();
  }

  @Test
  void aRealDatabaseFailureWhileLoadingStillIsAStorageFailure() {
    var fixture = fixture();
    when(fixture.chains().loadRuntime(ModelFunction.AUTHORING))
        .thenThrow(new CannotGetJdbcConnectionException("jdbc password"));

    assertThatThrownBy(() -> fixture.service().load(ModelFunction.AUTHORING))
        .isInstanceOf(ModelAssignmentPersistenceException.class);
  }

  @Test
  void changingTheGlobalEvaluatorKeepsTheCoursesThatUseAiOnThePreviousOne() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var candidates = mock(ModelAssignmentCandidatePort.class);
    var notices = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.class);
    var service = new ModelAssignmentService(configs, candidates, mock(ModelCandidateChainPort.class),
        mock(ProviderAvailabilityPort.class), notices);
    UUID previous = UUID.randomUUID();
    UUID next = UUID.randomUUID();
    UUID admin = UUID.randomUUID();
    when(configs.findDeploymentId(ModelFunction.EVALUATOR)).thenReturn(java.util.Optional.of(previous));
    when(candidates.lockDeployments(List.of(next)))
        .thenReturn(List.of(deployment(next, "fake", "ENABLED", "ACTIVE")));

    service.replaceSingle(ModelFunction.EVALUATOR, next, new CallerIdentity("admin", admin, null, null));

    verify(notices).pinAndNotify(previous, next, admin);
  }

  @Test
  void theSameEvaluatorAFirstOneOrAnotherFunctionNotifiesNoCourse() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var candidates = mock(ModelAssignmentCandidatePort.class);
    var notices = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.class);
    var service = new ModelAssignmentService(configs, candidates, mock(ModelCandidateChainPort.class),
        mock(ProviderAvailabilityPort.class), notices);
    UUID model = UUID.randomUUID();
    var actor = new CallerIdentity("admin", UUID.randomUUID(), null, null);
    when(candidates.lockDeployments(List.of(model)))
        .thenReturn(List.of(deployment(model, "fake", "ENABLED", "ACTIVE")));

    service.replaceSingle(ModelFunction.EVALUATOR, model, actor);
    when(configs.findDeploymentId(ModelFunction.EVALUATOR)).thenReturn(java.util.Optional.of(model));
    service.replaceSingle(ModelFunction.EVALUATOR, model, actor);
    when(configs.findDeploymentId(ModelFunction.MODERATOR)).thenReturn(java.util.Optional.of(UUID.randomUUID()));
    service.replaceSingle(ModelFunction.MODERATOR, model, actor);

    org.mockito.Mockito.verifyNoInteractions(notices);
  }

  @Test
  void legacyReplacementKeepsNonTutorAssignmentsOutsideCandidateEligibility() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var candidates = mock(ModelAssignmentCandidatePort.class);
    var chains = mock(ModelCandidateChainPort.class);
    var providers = mock(ProviderAvailabilityPort.class);
    var service = new ModelAssignmentService(configs, candidates, chains, providers,
        org.mockito.Mockito.mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.class));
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
  void anEmbeddingModelCannotBeTheGlobalAgent() {
    var fixture = fixture();
    UUID embedding = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(List.of(embedding)))
        .thenReturn(List.of(deployment(embedding, "embedding")));

    assertThatThrownBy(() -> fixture.service().replaceSingle(ModelFunction.AGENT, embedding, actor()))
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_KIND_MISMATCH",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "AGENT", "expectedKind", "chat")));
    verify(fixture.configs(), times(0)).upsert(ModelFunction.AGENT, embedding, actor());
  }

  @Test
  void globalEmbeddingsOnlyAcceptEmbeddingModels() {
    var fixture = fixture();
    UUID chat = UUID.randomUUID();
    UUID embedding = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(List.of(chat))).thenReturn(List.of(deployment(chat, "chat")));
    when(fixture.candidates().lockDeployments(List.of(embedding)))
        .thenReturn(List.of(deployment(embedding, "embedding")));

    assertThatThrownBy(() -> fixture.service().replaceSingle(ModelFunction.EMBEDDING, chat, actor()))
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_KIND_MISMATCH",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "EMBEDDING", "expectedKind", "embedding")));
    fixture.service().replaceSingle(ModelFunction.EMBEDDING, embedding, actor());
    verify(fixture.configs()).upsert(org.mockito.ArgumentMatchers.eq(ModelFunction.EMBEDDING),
        org.mockito.ArgumentMatchers.eq(embedding), org.mockito.ArgumentMatchers.any());
  }

  @Test
  void aModerationClassifierCannotBeTheGlobalTutorBackup() {
    var fixture = fixture();
    UUID principal = UUID.randomUUID();
    UUID classifier = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(anyList()))
        .thenReturn(List.of(deployment(principal, "chat"), deployment(classifier, "moderation")));

    assertThatThrownBy(() -> fixture.service().replaceCandidates(ModelFunction.TUTOR, principal,
        List.of(new ModelAssignmentService.Backup(classifier, 1)), actor()))
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_KIND_MISMATCH",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "TUTOR", "expectedKind", "chat")));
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
  void onlyTutorAndSocialModerationAcceptACandidateChain() {
    var fixture = fixture();

    assertThatThrownBy(() -> fixture.service().replaceCandidates(
            ModelFunction.EVALUATOR, UUID.randomUUID(), List.of(), actor()))
        .hasMessage("La función no admite cadena de candidatos")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_FUNCTION_NOT_SUPPORTED",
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
        .hasMessage("La cadena admite hasta 2 respaldos")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_SIZE_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("min", 1, "max", 2)));
    assertThatThrownBy(() -> fixture.service().replaceCandidates(
            ModelFunction.TUTOR, UUID.randomUUID(), tooMany, actor()))
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_SIZE_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("min", 1, "max", 2)));
    verifyNoInteractions(fixture.candidates());
  }

  // Decisión del 2026-10-21: la key personal de un docente nunca es de la plataforma.
  @Test
  void aTeachersPersonalKeyCannotBeAssignedGlobally() {
    var fixture = fixture();
    UUID personal = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(List.of(personal))).thenReturn(List.of(
        new ModelAssignmentCandidatePort.AdminDeployment(personal, "ENABLED", UUID.randomUUID(), "fake", "ACTIVE",
            "fake", null, UUID.randomUUID(), "chat")));

    assertThatThrownBy(() -> fixture.service().replaceSingle(ModelFunction.MODERATOR, personal, actor()))
        .hasMessageContaining("key personal")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_FOREIGN_SCOPE",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("deploymentId", personal)));
  }

  // B16: la promoción de la calibración reasigna EVALUATOR con replaceSingle; una key personal no llega.
  @Test
  void aTeachersPersonalKeyCannotBecomeTheGlobalEvaluator() {
    var fixture = fixture();
    UUID personal = UUID.randomUUID();
    when(fixture.candidates().lockDeployments(List.of(personal))).thenReturn(List.of(
        new ModelAssignmentCandidatePort.AdminDeployment(personal, "ENABLED", UUID.randomUUID(), "fake", "ACTIVE",
            "fake", null, UUID.randomUUID(), "chat")));

    assertThatThrownBy(() -> fixture.service().replaceSingle(ModelFunction.EVALUATOR, personal, actor()))
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_FOREIGN_SCOPE",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("deploymentId", personal)));
    verify(fixture.configs(), times(0)).upsert(ModelFunction.EVALUATOR, personal, actor());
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

  @Test
  void socialModerationStoresTheSafeguardAsPrincipalAndOmniAsBackup() {
    var fixture = fixture();
    UUID safeguard = UUID.randomUUID();
    UUID omni = UUID.randomUUID();
    lockedClassifiers(fixture, Map.of(safeguard, "openai/gpt-oss-safeguard-20b", omni, "omni-moderation-latest"));

    var result = fixture.service().replaceCandidates(ModelFunction.SOCIAL_MODERATION, safeguard,
        List.of(new ModelAssignmentService.Backup(omni, 1)), actor());

    assertThat(result.function()).isEqualTo(ModelFunction.SOCIAL_MODERATION);
    verify(fixture.configs()).upsertPreservingEnabled(
        org.mockito.ArgumentMatchers.eq(ModelFunction.SOCIAL_MODERATION), org.mockito.ArgumentMatchers.eq(safeguard),
        org.mockito.ArgumentMatchers.any(CallerIdentity.class));
    verify(fixture.candidates()).insertBackup(ModelFunction.SOCIAL_MODERATION, 1, omni);
  }

  @Test
  void socialModerationTakesOnlyOneBackupBeforeLocking() {
    var fixture = fixture();

    assertThatThrownBy(() -> fixture.service().replaceCandidates(ModelFunction.SOCIAL_MODERATION,
            UUID.randomUUID(), List.of(new ModelAssignmentService.Backup(UUID.randomUUID(), 1),
                new ModelAssignmentService.Backup(UUID.randomUUID(), 2)), actor()))
        .hasMessage("La cadena admite hasta 1 respaldos")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_SIZE_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("min", 1, "max", 1)));
    verifyNoInteractions(fixture.candidates());
  }

  @Test
  void socialModerationRejectsAModelThatIsNotAClassifier() {
    var fixture = fixture();
    UUID chat = UUID.randomUUID();
    lockedClassifiers(fixture, Map.of(chat, "openai/gpt-oss-20b"));

    assertThatThrownBy(() -> fixture.service().replaceCandidates(
            ModelFunction.SOCIAL_MODERATION, chat, List.of(), actor()))
        .hasMessage("La moderación social solo admite clasificadores de moderación")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_KIND_MISMATCH",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "SOCIAL_MODERATION", "expectedKind", "moderation")));
    verify(fixture.configs(), times(0)).upsertPreservingEnabled(
        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
  }

  @Test
  void socialModerationRejectsTwoClassifiersOfTheSameKind() {
    var fixture = fixture();
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    lockedClassifiers(fixture, Map.of(first, "omni-moderation-latest", second, "OMNI-MODERATION-LATEST"));

    assertThatThrownBy(() -> fixture.service().replaceCandidates(ModelFunction.SOCIAL_MODERATION, first,
            List.of(new ModelAssignmentService.Backup(second, 1)), actor()))
        .hasMessage("El principal y el respaldo tienen que ser clasificadores distintos")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_CLASSIFIERS_NOT_DISTINCT",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "SOCIAL_MODERATION")));
  }

  @Test
  void theSingleAssignmentOfSocialModerationAlsoRequiresAClassifier() {
    var fixture = fixture();
    UUID chat = UUID.randomUUID();
    UUID safeguard = UUID.randomUUID();
    lockedClassifiers(fixture, Map.of(chat, "openai/gpt-oss-120b", safeguard, "openai/gpt-oss-safeguard-20b"));

    assertThatThrownBy(() -> fixture.service().replaceSingle(ModelFunction.SOCIAL_MODERATION, chat, actor()))
        .hasMessage("La moderación social solo admite clasificadores de moderación")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_KIND_MISMATCH",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "SOCIAL_MODERATION", "expectedKind", "moderation")));
    fixture.service().replaceSingle(ModelFunction.SOCIAL_MODERATION, safeguard, actor());

    verify(fixture.configs()).upsert(
        org.mockito.ArgumentMatchers.eq(ModelFunction.SOCIAL_MODERATION), org.mockito.ArgumentMatchers.eq(safeguard),
        org.mockito.ArgumentMatchers.any(CallerIdentity.class));
  }

  @Test
  void aClassifierCannotBeAssignedToAChatFunction() {
    var fixture = fixture();
    UUID chat = UUID.randomUUID();
    UUID omni = UUID.randomUUID();
    lockedClassifiers(fixture, Map.of(chat, "openai/gpt-oss-120b", omni, "omni-moderation-latest"));

    assertThatThrownBy(() -> fixture.service().replaceSingle(ModelFunction.EVALUATOR, omni, actor()))
        .hasMessage("Un clasificador de moderación solo sirve para la moderación social")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_KIND_MISMATCH",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "EVALUATOR", "expectedKind", "chat")));
    assertThatThrownBy(() -> fixture.service().replaceCandidates(ModelFunction.TUTOR, chat,
            List.of(new ModelAssignmentService.Backup(omni, 1)), actor()))
        .hasMessage("Un clasificador de moderación solo sirve para la moderación social")
        .satisfies(error -> assertCoded(error, "LLM_DEPLOYMENT_KIND_MISMATCH",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "TUTOR", "expectedKind", "chat")));
    verify(fixture.configs(), times(0)).upsert(
        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    verify(fixture.configs(), times(0)).upsertPreservingEnabled(
        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
  }

  @Test
  void otherFunctionsStillHaveNoCandidateChain() {
    var fixture = fixture();

    assertThatThrownBy(() -> fixture.service().replaceCandidates(
            ModelFunction.EVALUATOR, UUID.randomUUID(), List.of(), actor()))
        .hasMessageContaining("no admite cadena de candidatos")
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_FUNCTION_NOT_SUPPORTED",
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "EVALUATOR")));
  }

  private static void lockedClassifiers(Fixture fixture, Map<UUID, String> models) {
    List<ModelAssignmentCandidatePort.AdminDeployment> locked = new java.util.ArrayList<>();
    models.forEach((id, model) -> {
      locked.add(deployment(id, "openai-compatible", "ENABLED", "ACTIVE"));
      when(fixture.chains().readLive(id)).thenReturn(new ModelCandidateChainPort.LiveCandidateState(
          true, "ENABLED", UUID.randomUUID(), "openai-compatible", model, true, "ACTIVE", "openai-compatible"));
    });
    when(fixture.candidates().lockDeployments(anyList())).thenAnswer(call -> {
      List<UUID> ids = call.getArgument(0);
      return locked.stream().filter(d -> ids.contains(d.id())).toList();
    });
  }

  private static Fixture fixture() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var candidates = mock(ModelAssignmentCandidatePort.class);
    var chains = mock(ModelCandidateChainPort.class);
    var providers = mock(ProviderAvailabilityPort.class);
    when(providers.isInstalled(anyString())).thenReturn(true);
    return new Fixture(configs, candidates, chains, providers,
        new ModelAssignmentService(configs, candidates, chains, providers,
        org.mockito.Mockito.mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.class)));
  }

  private static ModelAssignmentCandidatePort.AdminDeployment deployment(
      UUID id, String provider, String deploymentState, String credentialState) {
    return deployment(id, UUID.randomUUID(), provider, deploymentState, credentialState);
  }

  private static ModelAssignmentCandidatePort.AdminDeployment deployment(
      UUID id, UUID credential, String provider, String deploymentState, String credentialState) {
    return new ModelAssignmentCandidatePort.AdminDeployment(id, deploymentState, credential, provider,
        credentialState, provider, null, null, "chat");
  }

  private static ModelAssignmentCandidatePort.AdminDeployment deployment(UUID id, String kind) {
    return new ModelAssignmentCandidatePort.AdminDeployment(id, "ENABLED", UUID.randomUUID(), "fake", "ACTIVE",
        "fake", null, null, kind);
  }

  private static ModelAssignmentCandidatePort.AdminDeployment courseDeployment(UUID id) {
    return new ModelAssignmentCandidatePort.AdminDeployment(id, "ENABLED", UUID.randomUUID(), "fake", "ACTIVE",
        "fake", UUID.randomUUID(), null, "chat");
  }

  @Test
  void loadStillMapsARealStorageFailureToThePersistenceException() {
    var chains = mock(ModelCandidateChainPort.class);
    var service = new ModelAssignmentService(mock(FunctionModelAssignmentPort.class),
        mock(ModelAssignmentCandidatePort.class), chains, mock(ProviderAvailabilityPort.class),
        mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.class));
    when(chains.loadRuntime(ModelFunction.GENERATOR)).thenThrow(new CannotGetJdbcConnectionException("down"));

    assertThatThrownBy(() -> service.load(ModelFunction.GENERATOR))
        .isInstanceOf(ModelAssignmentPersistenceException.class);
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
