package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelAssignmentCandidatePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ModelAssignmentServiceJevTest {

  private static final String JEV_MODEL_ID = "typesafe/jev-1.13";
  private static final String SAFEGUARD_MODEL_ID = "openai/gpt-oss-safeguard-20b";
  private static final String OMNI_MODEL_ID = "omni-moderation-latest";

  @Test
  void jevAllowedAsModeratorSingleAssignment() {
    var fixture = fixture();
    UUID jevId = UUID.randomUUID();
    registerDeployment(fixture, jevId, JEV_MODEL_ID, "decision", UUID.randomUUID());

    fixture.service().replaceSingle(ModelFunction.MODERATOR, jevId, actor());

    verify(fixture.configs()).upsert(eq(ModelFunction.MODERATOR), eq(jevId), any());
    verify(fixture.candidates()).deleteBackups(ModelFunction.MODERATOR);
  }

  @Test
  void legacyJevWithChatKindAllowedAsModeratorSingleAssignment() {
    var fixture = fixture();
    UUID jevId = UUID.randomUUID();
    registerDeployment(fixture, jevId, JEV_MODEL_ID, "chat", UUID.randomUUID());

    fixture.service().replaceSingle(ModelFunction.MODERATOR, jevId, actor());

    verify(fixture.configs()).upsert(eq(ModelFunction.MODERATOR), eq(jevId), any());
  }

  @Test
  void jevRejectedInTutorSingleAssignment() {
    var fixture = fixture();
    UUID jevId = UUID.randomUUID();
    registerDeployment(fixture, jevId, JEV_MODEL_ID, "decision", UUID.randomUUID());

    assertThatThrownBy(() -> fixture.service().replaceSingle(ModelFunction.TUTOR, jevId, actor()))
        .satisfies(error -> {
          var coded = assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
              HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "TUTOR", "expectedKind", "chat"));
          assertThat(coded.getMessage())
              .isEqualTo("Jev es un modelo de decisiones: solo sirve para el clasificador del tutor"
                  + " y la moderación del chat");
        });
  }

  @Test
  void safeguardPrincipalAndJevBackupAllowedInSocialModeration() {
    var fixture = fixture();
    UUID safeguardId = UUID.randomUUID();
    UUID jevId = UUID.randomUUID();
    registerDeployment(fixture, safeguardId, SAFEGUARD_MODEL_ID, "moderation", UUID.randomUUID());
    registerDeployment(fixture, jevId, JEV_MODEL_ID, "decision", UUID.randomUUID());

    var result = fixture.service().replaceCandidates(ModelFunction.SOCIAL_MODERATION,
        safeguardId, List.of(new ModelAssignmentService.Backup(jevId, 1)), actor());

    assertThat(result.principalModelDeploymentId()).isEqualTo(safeguardId);
    assertThat(result.backups()).hasSize(1);
    assertThat(result.backups().getFirst().modelDeploymentId()).isEqualTo(jevId);
    verify(fixture.candidates()).insertBackup(ModelFunction.SOCIAL_MODERATION, 1, jevId);
  }

  @Test
  void jevPrincipalAndOmniBackupAllowedInSocialModeration() {
    var fixture = fixture();
    UUID jevId = UUID.randomUUID();
    UUID omniId = UUID.randomUUID();
    registerDeployment(fixture, jevId, JEV_MODEL_ID, "decision", UUID.randomUUID());
    registerDeployment(fixture, omniId, OMNI_MODEL_ID, "moderation", UUID.randomUUID());

    var result = fixture.service().replaceCandidates(ModelFunction.SOCIAL_MODERATION,
        jevId, List.of(new ModelAssignmentService.Backup(omniId, 1)), actor());

    assertThat(result.principalModelDeploymentId()).isEqualTo(jevId);
    assertThat(result.backups()).hasSize(1);
    assertThat(result.backups().getFirst().modelDeploymentId()).isEqualTo(omniId);
    verify(fixture.candidates()).insertBackup(ModelFunction.SOCIAL_MODERATION, 1, omniId);
  }

  @Test
  void twoJevModelsInSocialModerationRejectedForSameClassifierKind() {
    var fixture = fixture();
    UUID jev1 = UUID.randomUUID();
    UUID jev2 = UUID.randomUUID();
    registerDeployment(fixture, jev1, JEV_MODEL_ID, "decision", UUID.randomUUID());
    registerDeployment(fixture, jev2, "typesafe/jev-1.14", "decision", UUID.randomUUID());

    assertThatThrownBy(() -> fixture.service().replaceCandidates(ModelFunction.SOCIAL_MODERATION,
        jev1, List.of(new ModelAssignmentService.Backup(jev2, 1)), actor()))
        .satisfies(error -> {
          var coded = assertCoded(error, CatalogCodes.LLM_CHAIN_CLASSIFIERS_NOT_DISTINCT,
              HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "SOCIAL_MODERATION"));
          assertThat(coded.getMessage())
              .isEqualTo("El principal y el respaldo tienen que ser clasificadores distintos");
        });
  }

  @Test
  void safeguardClassifierRejectedInModeratorSingleAssignment() {
    var fixture = fixture();
    UUID safeguardId = UUID.randomUUID();
    registerDeployment(fixture, safeguardId, SAFEGUARD_MODEL_ID, "moderation", UUID.randomUUID());

    assertThatThrownBy(() -> fixture.service().replaceSingle(ModelFunction.MODERATOR, safeguardId, actor()))
        .satisfies(error -> assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "MODERATOR", "expectedKind", "chat")));
  }

  private static void registerDeployment(
      Fixture fixture, UUID id, String modelId, String kind, UUID credentialId) {
    var deployment = new ModelAssignmentCandidatePort.AdminDeployment(
        id, "ENABLED", credentialId, "openai-compatible", "ACTIVE", "openai-compatible", null, null, kind);
    when(fixture.chains().readLive(id)).thenReturn(new ModelCandidateChainPort.LiveCandidateState(
        true, "ENABLED", credentialId, "openai-compatible", modelId, true, "ACTIVE", "openai-compatible"));
    fixture.deployments().add(deployment);
  }

  private static Fixture fixture() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var candidates = mock(ModelAssignmentCandidatePort.class);
    var chains = mock(ModelCandidateChainPort.class);
    var providers = mock(ProviderAvailabilityPort.class);
    when(providers.isInstalled(anyString())).thenReturn(true);
    var deployments = new ArrayList<ModelAssignmentCandidatePort.AdminDeployment>();
    when(candidates.lockDeployments(anyList())).thenAnswer(call -> {
      List<UUID> ids = call.getArgument(0);
      return deployments.stream().filter(d -> ids.contains(d.id())).toList();
    });
    return new Fixture(configs, candidates, chains, providers, deployments,
        new ModelAssignmentService(configs, candidates, chains, providers,
        org.mockito.Mockito.mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.class)));
  }

  private static CallerIdentity actor() {
    return new CallerIdentity("admin-service", UUID.randomUUID(), "request-1", null);
  }

  private record Fixture(
      FunctionModelAssignmentPort configs,
      ModelAssignmentCandidatePort candidates,
      ModelCandidateChainPort chains,
      ProviderAvailabilityPort providers,
      List<ModelAssignmentCandidatePort.AdminDeployment> deployments,
      ModelAssignmentService service) { }
}
