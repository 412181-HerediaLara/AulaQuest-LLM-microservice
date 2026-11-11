package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.MAPPER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.ChallengeContext;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.ExternalTemplateRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.ExternalValidationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.PromptPreviewRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.ProposalRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ExternalBundleService.ExternalTemplate;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ExternalBundleService.ExternalValidation;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenCasesAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.application.service.platform.PlatformAiBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Casos de prueba nuevos de una plantilla institucional: solo admin, con el alcance de plataforma. */
class AdminGoldenSetAuthoringControllerTest {
  private ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.Binding institutionalOwner;

  @org.junit.jupiter.api.BeforeEach
  void bindInstitutionalOwner() {
    institutionalOwner = new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext()
        .bindOrganization(TestOrganization.ID);
  }

  @org.junit.jupiter.api.AfterEach
  void unbindInstitutionalOwner() {
    institutionalOwner.close();
  }

  private static final UUID PLATFORM = TestOrganization.ID;
  private static final UUID TEMPLATE = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);

  private final GoldenCasesAuthoringService service = mock(GoldenCasesAuthoringService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final PlatformAiBudget budget = mock(PlatformAiBudget.class);
  private final AdminGoldenSetAuthoringController controller =
      new AdminGoldenSetAuthoringController(service, auth, budget);

  AdminGoldenSetAuthoringControllerTest() {
    when(auth.requireHumanAdminOrInstitutionalManager()).thenReturn(ACTOR);
  }

  private static AuthoringJob job(AuthoringJobStatus status) {
    return new AuthoringJob(UUID.randomUUID(), new AuthoringJob.Owner(PLATFORM, ACTOR.delegatedUserId()),
        AuthoringJobKind.GOLDEN_SET_PROPOSAL, status, 1, new AuthoringJob.Payload(null, null, null));
  }

  @Test
  void thePromptPreviewAcceptsAMissingBodyAndUsesThePlatformScope() {
    when(service.promptPreview(PLATFORM, TEMPLATE, null))
        .thenReturn(new GoldenCasesAuthoringService.Preview("prompt", "v1", 3));
    when(service.promptPreview(PLATFORM, TEMPLATE, 5))
        .thenReturn(new GoldenCasesAuthoringService.Preview("prompt", "v1", 5));

    assertThat(controller.promptPreview(TEMPLATE, null).caseCount()).isEqualTo(3);
    assertThat(controller.promptPreview(TEMPLATE, new PromptPreviewRequest(5)).caseCount()).isEqualTo(5);
  }

  @Test
  void theExternalTemplateAndValidationAreMappedToTheWire() {
    when(service.externalTemplate(PLATFORM, TEMPLATE, "p", 4))
        .thenReturn(new ExternalTemplate(1, "instrucciones", MAPPER.createObjectNode()));
    var bad = new BundleViolation("golden_cases[0].reference_scores.claridad", "OUT_OF_RANGE", "Nota fuera de rango");
    when(service.externalValidation(PLATFORM, TEMPLATE, "texto"))
        .thenReturn(new ExternalValidation(false, List.of(bad), null));

    var template = controller.externalTemplate(TEMPLATE, new ExternalTemplateRequest("p", 4));
    var validation = controller.externalValidation(TEMPLATE, new ExternalValidationRequest("texto"));

    assertThat(template.instructionsText()).isEqualTo("instrucciones");
    assertThat(validation.valid()).isFalse();
    assertThat(validation.errors()).singleElement().satisfies(e -> assertThat(e.path()).isEqualTo(bad.path()));
  }

  @Test
  void aProposalChecksThePlatformBudgetAndReturns202WithTheJob() {
    var queued = job(AuthoringJobStatus.QUEUED);
    UUID key = UUID.randomUUID();
    when(service.requestProposal(any(), eq(ACTOR))).thenReturn(queued);
    when(service.findProposal(PLATFORM, TEMPLATE, queued.id(), ACTOR))
        .thenReturn(Optional.of(new GoldenCasesAuthoringService.Proposal(queued, null, List.of("a"))));

    var response = controller.requestProposal(TEMPLATE, key,
        new ProposalRequest("prompt", 4, new ChallengeContext("enunciado")));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(response.getBody().id()).isEqualTo(queued.id());
    assertThat(response.getBody().status()).isEqualTo("QUEUED");
    verify(budget).requireRoom();
    var sent = ArgumentCaptor.forClass(GoldenCasesAuthoringService.ProposalRequest.class);
    verify(service).requestProposal(sent.capture(), eq(ACTOR));
    assertThat(sent.getValue()).isEqualTo(new GoldenCasesAuthoringService.ProposalRequest(PLATFORM, TEMPLATE,
        "prompt", "enunciado", 4, key));
  }

  @Test
  void repeatingAKeyDoesNotSpendBudgetAgain() {
    var queued = job(AuthoringJobStatus.RUNNING);
    UUID key = UUID.randomUUID();
    when(service.isReplay(PLATFORM, key, ACTOR)).thenReturn(true);
    when(service.requestProposal(any(), eq(ACTOR))).thenReturn(queued);
    when(service.findProposal(PLATFORM, TEMPLATE, queued.id(), ACTOR))
        .thenReturn(Optional.of(new GoldenCasesAuthoringService.Proposal(queued, null, List.of())));

    controller.requestProposal(TEMPLATE, key, new ProposalRequest("prompt", null, null));

    verify(budget, never()).requireRoom();
  }

  @Test
  void readingAProposalOfAnotherAdminOrAMissingOneIsA404() {
    var mine = job(AuthoringJobStatus.RUNNING);
    when(service.findProposal(PLATFORM, TEMPLATE, mine.id(), ACTOR))
        .thenReturn(Optional.of(new GoldenCasesAuthoringService.Proposal(mine, null, List.of())));

    assertThat(controller.proposal(TEMPLATE, mine.id()).status()).isEqualTo("RUNNING");
    assertThatThrownBy(() -> controller.proposal(TEMPLATE, UUID.randomUUID()))
        .isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
  }

  @Test
  void someoneWhoIsNotAnAdminNeverReachesTheService() {
    when(auth.requireHumanAdminOrInstitutionalManager()).thenThrow(new PermissionDeniedException());

    assertThatThrownBy(() -> controller.promptPreview(TEMPLATE, null)).isInstanceOf(PermissionDeniedException.class);
    assertThatThrownBy(() -> controller.requestProposal(TEMPLATE, null, new ProposalRequest("p", null, null)))
        .isInstanceOf(PermissionDeniedException.class);
    assertThatThrownBy(() -> controller.proposal(TEMPLATE, UUID.randomUUID()))
        .isInstanceOf(PermissionDeniedException.class);
    verifyNoInteractions(service, budget);
  }
}
