package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAssistDtos.AssistRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.DimensionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationModelChoicesService;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringBlockedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringLockService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.RubricAssistService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

/** Modo A: 202 + consulta, solo los trabajos propios y 429 con Retry-After. */
class CourseRubricAssistControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);
  private static final List<DimensionRequest> DIMS = List.of(
      new DimensionRequest("autonomia", "Autonomía", BigDecimal.valueOf(60), "Razona antes de pedir"),
      new DimensionRequest("claridad", "Claridad", BigDecimal.valueOf(40), "Explica con claridad"));
  private static final AuthoringJob.Owner OWNER = new AuthoringJob.Owner(COURSE, ACTOR.delegatedUserId());

  private final RubricAssistService service = mock(RubricAssistService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final CalibrationModelChoicesService models = mock(CalibrationModelChoicesService.class);
  private final CourseRubricAssistController controller =
      new CourseRubricAssistController(service, auth, courses, BundleFixtures.MAPPER, models);

  CourseRubricAssistControllerTest() {
    when(auth.requirePermittedUser()).thenReturn(ACTOR);
    when(service.defaultCaseCount()).thenReturn(3);
  }

  private static AuthoringJob job(AuthoringJobKind kind, AuthoringJobStatus status, String result) {
    return new AuthoringJob(UUID.randomUUID(), OWNER, kind, status, 1, new AuthoringJob.Payload(null, result, null));
  }

  @Test
  void requestingAPreflightAnswers202WithTheQueuedJob() {
    when(service.requestPreflight(any(), eq(ACTOR))).thenReturn(job(AuthoringJobKind.RUBRIC_PREFLIGHT,
        AuthoringJobStatus.QUEUED, null));

    var response = controller.requestPreflight(COURSE, null, new AssistRequest("Evaluá", DIMS, null, null, null));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(response.getBody().status()).isEqualTo("QUEUED");
    assertThat(response.getBody().result()).isNull();
    var request = ArgumentCaptor.forClass(RubricAssistService.Request.class);
    verify(service).requestPreflight(request.capture(), eq(ACTOR));
    assertThat(request.getValue().input().caseCount()).isEqualTo(3);
    verify(courses).requireCourseMutation(COURSE, ACTOR);
  }

  @Test
  void aFinishedPreflightShowsWhatIsMissingInSnakeCase() {
    UUID id = UUID.randomUUID();
    when(service.find(COURSE, AuthoringJobKind.RUBRIC_PREFLIGHT, id, ACTOR)).thenReturn(Optional.of(
        job(AuthoringJobKind.RUBRIC_PREFLIGHT, AuthoringJobStatus.COMPLETED, "{\"sufficient\":false,\"missing\":"
            + "[{\"dimensionKey\":\"claridad\",\"reason\":\"falta\"}],\"fingerprint\":\"f\"}")));

    var response = controller.preflight(COURSE, id);

    assertThat(response.result().path("sufficient").asBoolean()).isFalse();
    assertThat(response.result().at("/missing/0/dimension_key").asText()).isEqualTo("claridad");
    assertThat(response.result().has("fingerprint")).isFalse();
  }

  @Test
  void aFinishedProposalCarriesTheBundleAndOthersAreNotFound() {
    UUID id = UUID.randomUUID();
    when(service.find(COURSE, AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL, id, ACTOR)).thenReturn(Optional.of(
        job(AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL, AuthoringJobStatus.COMPLETED,
            BundleFixtures.bundle(3).toString())));
    assertThat(controller.proposal(COURSE, id).result().get("golden_cases")).hasSize(3);

    when(service.find(COURSE, AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL, id, ACTOR)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> controller.proposal(COURSE, id)).isInstanceOf(ResponseStatusException.class);
    when(service.find(COURSE, AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL, id, ACTOR)).thenReturn(Optional.of(
        job(AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL, AuthoringJobStatus.COMPLETED, "{roto")));
    assertThatThrownBy(() -> controller.proposal(COURSE, id)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void theProposalNeedsAPreflightIdAndAValidRequest() {
    when(service.requestProposal(any(), any(), eq(ACTOR))).thenReturn(job(AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL,
        AuthoringJobStatus.QUEUED, null));
    UUID preflight = UUID.randomUUID();

    assertThat(controller.requestProposal(COURSE, null, new AssistRequest("Evaluá", DIMS, 5, preflight, null))
        .getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    verify(service).requestProposal(any(), eq(preflight), eq(ACTOR));
    assertThatThrownBy(() -> controller.requestProposal(COURSE, null, new AssistRequest("Evaluá", DIMS, 3, null, null)))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.requestPreflight(COURSE, null, new AssistRequest(" ", DIMS, 3, null, null)))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.requestPreflight(COURSE, null, new AssistRequest("Evaluá", DIMS, 7, null, null)))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void theLockIsReadAndAStrangerNeverReachesTheService() {
    when(service.lock(COURSE, ACTOR)).thenReturn(new AuthoringLockService.LockStatus(true,
        Instant.parse("2026-10-30T12:10:00Z"), 3));
    var lock = controller.lock(COURSE);
    assertThat(lock.blocked()).isTrue();
    assertThat(lock.attemptsUsed()).isEqualTo(3);

    var denied = mock(CourseAuthorization.class);
    doThrow(new CodedException("FORBIDDEN", "no")).when(denied).requireCourseMutation(COURSE, ACTOR);
    var blockedController = new CourseRubricAssistController(mock(RubricAssistService.class), auth, denied,
        BundleFixtures.MAPPER, models);
    assertThatThrownBy(() -> blockedController.lock(COURSE)).isInstanceOf(CodedException.class);
  }

  @Test
  void aBlockedTeacherGets429WithRetryAfter() {
    var handler = new RubricAuthoringExceptionHandler();
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", "req-1");

    var response = handler.blocked(new AuthoringBlockedException(Instant.parse("2026-10-30T12:10:00Z"), 480),
        request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("480");
    assertThat(response.getBody().getProperties()).containsEntry("code", "EVALUATION_AUTHORING_BLOCKED")
        .containsEntry("retry_after", 480L).containsEntry("blocked_until", "2026-10-30T12:10:00Z");
  }

  private void offering(UUID deployment) {
    var model = new CalibrationModelChoicesService.Model(deployment, "groq", "cred", "llama", 1,
        CalibrationModelChoicesService.Source.CANDIDATE);
    when(models.choices(COURSE)).thenReturn(new CalibrationModelChoicesService.Choices(deployment, List.of(model)));
  }

  @Test
  void aChosenModelTheCourseOffersTravelsInThePreflightAndTheProposal() {
    UUID deployment = UUID.randomUUID();
    offering(deployment);
    when(service.requestPreflight(any(), eq(ACTOR))).thenReturn(job(AuthoringJobKind.RUBRIC_PREFLIGHT,
        AuthoringJobStatus.QUEUED, null));
    when(service.requestProposal(any(), any(), eq(ACTOR))).thenReturn(job(AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL,
        AuthoringJobStatus.QUEUED, null));

    controller.requestPreflight(COURSE, null, new AssistRequest("Evaluá", DIMS, null, null, deployment));
    controller.requestProposal(COURSE, null, new AssistRequest("Evaluá", DIMS, 3, UUID.randomUUID(), deployment));

    var preflight = ArgumentCaptor.forClass(RubricAssistService.Request.class);
    verify(service).requestPreflight(preflight.capture(), eq(ACTOR));
    assertThat(preflight.getValue().input().deploymentId()).isEqualTo(deployment);
    var proposal = ArgumentCaptor.forClass(RubricAssistService.Request.class);
    verify(service).requestProposal(proposal.capture(), any(), eq(ACTOR));
    assertThat(proposal.getValue().input().deploymentId()).isEqualTo(deployment);
  }

  @Test
  void withoutAModelTheInputKeepsTheGeneratorDefaultAndTheListIsNotRead() {
    when(service.requestPreflight(any(), eq(ACTOR))).thenReturn(job(AuthoringJobKind.RUBRIC_PREFLIGHT,
        AuthoringJobStatus.QUEUED, null));

    controller.requestPreflight(COURSE, null, new AssistRequest("Evaluá", DIMS, null, null, null));

    var request = ArgumentCaptor.forClass(RubricAssistService.Request.class);
    verify(service).requestPreflight(request.capture(), eq(ACTOR));
    assertThat(request.getValue().input().deploymentId()).isNull();
    verifyNoInteractions(models);
  }

  @Test
  void aModelTheCourseDoesNotOfferIs422OnDeploymentIdAndNothingIsQueued() {
    offering(UUID.randomUUID());
    var foreign = new AssistRequest("Evaluá", DIMS, 3, UUID.randomUUID(), UUID.randomUUID());

    assertThatThrownBy(() -> controller.requestPreflight(COURSE, null, foreign)).isInstanceOf(CodedException.class)
        .hasMessageContaining("candidato");
    assertThatThrownBy(() -> controller.requestProposal(COURSE, null, foreign)).isInstanceOf(CodedException.class);
    verify(service, never()).requestPreflight(any(), any());
    verify(service, never()).requestProposal(any(), any(), any());
  }
}
