package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAssistDtos.AssistRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.DimensionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.RubricAssistService;
import ar.edu.utn.frc.tup.piv.llm.application.service.platform.PlatformAiBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PlatformAuthoringScope;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

/** Modo A institucional: el modelo elegido se valida contra los candidatos de la plataforma. */
class AdminRubricAssistControllerTest {
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);
  private static final List<DimensionRequest> DIMS = List.of(
      new DimensionRequest("autonomia", "Autonomía", BigDecimal.valueOf(60), "Razona antes de pedir"),
      new DimensionRequest("claridad", "Claridad", BigDecimal.valueOf(40), "Explica con claridad"));
  private static final UUID CANDIDATE = UUID.randomUUID();

  private final RubricAssistService service = mock(RubricAssistService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final PlatformAiBudget budget = mock(PlatformAiBudget.class);
  private final ProviderCredentialRepository deployments = mock(ProviderCredentialRepository.class);
  private final AdminRubricAssistController controller =
      new AdminRubricAssistController(service, auth, budget, BundleFixtures.MAPPER, deployments);

  AdminRubricAssistControllerTest() {
    when(auth.requireHumanAdminOrInstitutionalManager()).thenReturn(ACTOR);
    when(service.defaultCaseCount()).thenReturn(3);
    var owner = new AuthoringJob.Owner(PlatformAuthoringScope.ID, ACTOR.delegatedUserId());
    when(service.requestPreflight(any(), eq(ACTOR))).thenReturn(new AuthoringJob(UUID.randomUUID(), owner,
        AuthoringJobKind.RUBRIC_PREFLIGHT, AuthoringJobStatus.QUEUED, 0, new AuthoringJob.Payload("{}", null, null)));
    when(service.requestProposal(any(), any(), eq(ACTOR))).thenReturn(new AuthoringJob(UUID.randomUUID(), owner,
        AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL, AuthoringJobStatus.QUEUED, 0,
        new AuthoringJob.Payload("{}", null, null)));
  }

  private void candidates(UUID... ids) {
    var all = new java.util.ArrayList<ProviderCredentialRepository.Deployment>();
    for (UUID id : ids) {
      all.add(new ProviderCredentialRepository.Deployment(
          new ProviderCredentialRepository.DeploymentIdentity(id, UUID.randomUUID(), "groq", "cred", "llama"),
          new ProviderCredentialRepository.DeploymentStatus("ENABLED", Instant.now(), 1, null, Map.of())));
    }
    when(deployments.deployments()).thenReturn(all);
  }

  @Test
  void aPlatformCandidateTravelsInThePreflightAndTheProposal() {
    candidates(CANDIDATE);

    var preflight = controller.requestPreflight(null, new AssistRequest("Evaluá", DIMS, null, null, CANDIDATE));
    var proposal = controller.requestProposal(null, new AssistRequest("Evaluá", DIMS, 3, UUID.randomUUID(), CANDIDATE));

    assertThat(preflight.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(proposal.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    var first = ArgumentCaptor.forClass(RubricAssistService.Request.class);
    verify(service).requestPreflight(first.capture(), eq(ACTOR));
    assertThat(first.getValue().input().deploymentId()).isEqualTo(CANDIDATE);
    var second = ArgumentCaptor.forClass(RubricAssistService.Request.class);
    verify(service).requestProposal(second.capture(), any(), eq(ACTOR));
    assertThat(second.getValue().input().deploymentId()).isEqualTo(CANDIDATE);
  }

  @Test
  void withoutAModelNothingChangesAndTheCandidatesAreNotRead() {
    controller.requestPreflight(null, new AssistRequest("Evaluá", DIMS, null, null, null));

    var request = ArgumentCaptor.forClass(RubricAssistService.Request.class);
    verify(service).requestPreflight(request.capture(), eq(ACTOR));
    assertThat(request.getValue().input().deploymentId()).isNull();
    verifyNoInteractions(deployments);
  }

  @Test
  void aModelThatIsNotAPlatformCandidateIs422BeforeSpendingBudgetOrQueueing() {
    candidates(CANDIDATE);
    var foreign = new AssistRequest("Evaluá", DIMS, 3, UUID.randomUUID(), UUID.randomUUID());

    assertThatThrownBy(() -> controller.requestPreflight(null, foreign)).isInstanceOf(CodedException.class)
        .hasMessageContaining("candidato");
    assertThatThrownBy(() -> controller.requestProposal(null, foreign)).isInstanceOf(CodedException.class);
    verify(service, never()).requestPreflight(any(), any());
    verify(service, never()).requestProposal(any(), any(), any());
    verify(budget, never()).requireRoom();
  }
}
