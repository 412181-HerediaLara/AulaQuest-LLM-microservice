package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.MAPPER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.ChallengeContext;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.ExternalTemplateRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.ExternalValidationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.PromptPreviewRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.ProposalRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ExternalBundleService.ExternalTemplate;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ExternalBundleService.ExternalValidation;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenCasesAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Casos de prueba de una rúbrica publicada: solo docentes del curso, y cada uno ve lo suyo. */
class CourseGoldenSetAuthoringControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID PACK = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);

  private final GoldenCasesAuthoringService service = mock(GoldenCasesAuthoringService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final CourseGoldenSetAuthoringController controller =
      new CourseGoldenSetAuthoringController(service, auth, courses);

  CourseGoldenSetAuthoringControllerTest() {
    when(auth.requirePermittedUser()).thenReturn(ACTOR);
  }

  private static AuthoringJob job(AuthoringJobStatus status) {
    return new AuthoringJob(UUID.randomUUID(), new AuthoringJob.Owner(COURSE, ACTOR.delegatedUserId()),
        AuthoringJobKind.GOLDEN_SET_PROPOSAL, status, 1, new AuthoringJob.Payload(null, null, null));
  }

  @Test
  void thePromptPreviewAcceptsAMissingBodyAndReturnsThePromptOfTheRubric() {
    when(service.promptPreview(COURSE, PACK, null))
        .thenReturn(new GoldenCasesAuthoringService.Preview("prompt", "v1", 3));
    when(service.promptPreview(COURSE, PACK, 5))
        .thenReturn(new GoldenCasesAuthoringService.Preview("prompt", "v1", 5));

    var response = controller.promptPreview(COURSE, PACK, null);

    assertThat(response.userPrompt()).isEqualTo("prompt");
    assertThat(response.caseCount()).isEqualTo(3);
    assertThat(controller.promptPreview(COURSE, PACK, new PromptPreviewRequest(5)).caseCount()).isEqualTo(5);
    verify(courses, org.mockito.Mockito.times(2)).requireCourseMutation(COURSE, ACTOR);
  }

  @Test
  void theExternalTemplateAndValidationAreMappedToTheWire() {
    when(service.externalTemplate(COURSE, PACK, "p", 4))
        .thenReturn(new ExternalTemplate(1, "instrucciones", MAPPER.createObjectNode()));
    var bad = new BundleViolation("golden_cases[0].reference_scores.claridad", "OUT_OF_RANGE", "Nota fuera de rango");
    when(service.externalValidation(COURSE, PACK, "texto"))
        .thenReturn(new ExternalValidation(false, List.of(bad), null));

    var template = controller.externalTemplate(COURSE, PACK, new ExternalTemplateRequest("p", 4));
    var validation = controller.externalValidation(COURSE, PACK, new ExternalValidationRequest("texto"));

    assertThat(template.instructionsText()).isEqualTo("instrucciones");
    assertThat(validation.valid()).isFalse();
    assertThat(validation.errors()).singleElement().satisfies(e -> assertThat(e.path()).isEqualTo(bad.path()));
    assertThat(validation.bundle()).isNull();
  }

  @Test
  void aProposalReturns202WithTheJobAndPassesTheIdempotencyKeyAndStatement() {
    var queued = job(AuthoringJobStatus.QUEUED);
    UUID key = UUID.randomUUID();
    when(service.requestProposal(any(), eq(ACTOR))).thenReturn(queued);
    when(service.findProposal(COURSE, PACK, queued.id(), ACTOR))
        .thenReturn(Optional.of(new GoldenCasesAuthoringService.Proposal(queued, null, List.of("a"))));

    var response = controller.requestProposal(COURSE, PACK, key,
        new ProposalRequest("prompt", 4, new ChallengeContext("enunciado")));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(response.getBody().id()).isEqualTo(queued.id());
    assertThat(response.getBody().status()).isEqualTo("QUEUED");
    assertThat(response.getBody().result()).isNull();
    var sent = ArgumentCaptor.forClass(GoldenCasesAuthoringService.ProposalRequest.class);
    verify(service).requestProposal(sent.capture(), eq(ACTOR));
    assertThat(sent.getValue()).isEqualTo(new GoldenCasesAuthoringService.ProposalRequest(COURSE, PACK, "prompt",
        "enunciado", 4, key));
  }

  @Test
  void aProposalWithoutStatementSendsNull() {
    var queued = job(AuthoringJobStatus.QUEUED);
    when(service.requestProposal(any(), eq(ACTOR))).thenReturn(queued);
    when(service.findProposal(COURSE, PACK, queued.id(), ACTOR))
        .thenReturn(Optional.of(new GoldenCasesAuthoringService.Proposal(queued, null, List.of())));

    controller.requestProposal(COURSE, PACK, null, new ProposalRequest("prompt", null, null));

    var sent = ArgumentCaptor.forClass(GoldenCasesAuthoringService.ProposalRequest.class);
    verify(service).requestProposal(sent.capture(), eq(ACTOR));
    assertThat(sent.getValue().challengeStatement()).isNull();
  }

  @Test
  void readingAProposalOfAnotherPersonOrAMissingOneIsA404() {
    var mine = job(AuthoringJobStatus.RUNNING);
    when(service.findProposal(COURSE, PACK, mine.id(), ACTOR))
        .thenReturn(Optional.of(new GoldenCasesAuthoringService.Proposal(mine, null, List.of())));

    assertThat(controller.proposal(COURSE, PACK, mine.id()).status()).isEqualTo("RUNNING");
    assertThatThrownBy(() -> controller.proposal(COURSE, PACK, UUID.randomUUID()))
        .isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
  }

  @Test
  void someoneWhoIsNotATeacherOfTheCourseNeverReachesTheService() {
    doThrow(new PermissionDeniedException()).when(courses).requireCourseMutation(COURSE, ACTOR);

    assertThatThrownBy(() -> controller.promptPreview(COURSE, PACK, null))
        .isInstanceOf(PermissionDeniedException.class);
    assertThatThrownBy(() -> controller.requestProposal(COURSE, PACK, null, new ProposalRequest("p", null, null)))
        .isInstanceOf(PermissionDeniedException.class);
    verifyNoInteractions(service);
  }
}
