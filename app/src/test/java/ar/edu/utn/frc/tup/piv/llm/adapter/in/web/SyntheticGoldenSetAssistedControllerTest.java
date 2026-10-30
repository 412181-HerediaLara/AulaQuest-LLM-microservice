package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricDimensionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricDimensionRequest.AnchorRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricDimensionRequest.AnchorsRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.SyntheticGoldenSetProposalService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.server.ResponseStatusException;

/** Golden set asistido por la misma ruta: con rúbrica encola, sin rúbrica plantillas. */
class SyntheticGoldenSetAssistedControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null);

  private final ObjectMapper mapper = new ObjectMapper();
  private final SyntheticGoldenSetProposalService templates = mock(SyntheticGoldenSetProposalService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final EvaluatorAuthoringService authoring = mock(EvaluatorAuthoringService.class);

  SyntheticGoldenSetAssistedControllerTest() {
    when(auth.requirePermittedUserOrService()).thenReturn(ACTOR);
  }

  @SuppressWarnings("unchecked")
  private SyntheticGoldenSetController controller(EvaluatorAuthoringService service) {
    ObjectProvider<EvaluatorAuthoringService> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(service);
    return new SyntheticGoldenSetController(templates, auth, courses, provider, mapper);
  }

  private static List<RubricDimensionRequest> rubric() {
    var anchor = new AnchorRequest("conducta", 50, null);
    return List.of(new RubricDimensionRequest("autonomia", "Autonomía", BigDecimal.valueOf(100), "Intenta antes",
        new AnchorsRequest(anchor, anchor, anchor)));
  }

  private static SyntheticGoldenSetController.ProposeRequest assisted(Integer count) {
    return new SyntheticGoldenSetController.ProposeRequest(count, "Mirá la autonomía",
        new SyntheticGoldenSetController.ChallengeContext("ch-1", "Sumá una lista"), rubric());
  }

  private static AuthoringJob job(AuthoringJobStatus status, String result, String failure) {
    return new AuthoringJob(UUID.randomUUID(), new AuthoringJob.Owner(COURSE, null),
        AuthoringJobKind.GOLDEN_SET_PROPOSAL, status, 1, new AuthoringJob.Payload(null, result, failure));
  }

  @Test
  void withARubricTheProposalIsQueuedForTheAssistant() {
    var queued = job(AuthoringJobStatus.QUEUED, null, null);
    when(authoring.submit(any(), any())).thenReturn(queued);

    var response = controller(authoring).propose(COURSE, null, assisted(null));

    assertThat(response.getStatusCode().value()).isEqualTo(202);
    assertThat(response.getBody().state()).isEqualTo("QUEUED");
    assertThat(response.getBody().items()).isEmpty();
    var submission = ArgumentCaptor.forClass(EvaluatorAuthoringService.Submission.class);
    verify(authoring).submit(submission.capture(), any());
    var input = (GoldenSetProposalInput) submission.getValue().input();
    assertThat(input.count()).isEqualTo(GoldenSetProposalInput.MAX_CASES);
    assertThat(input.externalChallengeId()).isEqualTo("ch-1");
    verify(templates, never()).propose(any(), org.mockito.ArgumentMatchers.anyInt());
  }

  @Test
  void aFinishedProposalShowsEachCaseReadyToLoadWithItsSuggestedScores() throws Exception {
    var turns = List.of(new ProposedGoldenCase.Turn("STUDENT", "no sé"), new ProposedGoldenCase.Turn("TUTOR", "¿y?"));
    var result = new GoldenSetProposalResult("Sumá una lista", "ch-1",
        List.of(new ProposedGoldenCase("LOW", turns, Map.of("autonomia", 20), Map.of("autonomia", "pide todo"))),
        new GoldenSetProposalResult.Provenance("golden-case-v1", "fake"));
    var done = job(AuthoringJobStatus.COMPLETED, mapper.writeValueAsString(result), null);
    when(authoring.find(COURSE, AuthoringJobKind.GOLDEN_SET_PROPOSAL, done.id())).thenReturn(Optional.of(done));

    var proposal = controller(authoring).get(COURSE, done.id());
    var item = proposal.items().get(0);

    assertThat(item.author()).isEqualTo("Generador Asistido / LLM");
    assertThat(item.reviewState()).isEqualTo("DRAFT");
    assertThat(item.transcript().get(1).path("position").asInt()).isEqualTo(1);
    assertThat(item.challengeContext().path("external_challenge_id").asText()).isEqualTo("ch-1");
    assertThat(item.suggestion().referenceScores()).containsEntry("autonomia", 20);
    assertThat(item.id()).isEqualTo(controller(authoring).get(COURSE, done.id()).items().get(0).id());
    assertThat(mapper.writeValueAsString(proposal)).contains("\"reference_scores\"").doesNotContain("\"error\"");
  }

  @Test
  void aFailedProposalShowsItsCodeAndAChallengeWithoutIdIsFine() throws Exception {
    var failed = job(AuthoringJobStatus.FAILED, null, "INVALID_MODEL_OUTPUT");
    when(authoring.find(COURSE, AuthoringJobKind.GOLDEN_SET_PROPOSAL, failed.id())).thenReturn(Optional.of(failed));
    var result = new GoldenSetProposalResult("e", null, List.of(new ProposedGoldenCase("LOW",
        List.of(new ProposedGoldenCase.Turn("STUDENT", "a"), new ProposedGoldenCase.Turn("TUTOR", "b")),
        Map.of(), Map.of())), new GoldenSetProposalResult.Provenance("v", "m"));
    var done = job(AuthoringJobStatus.COMPLETED, mapper.writeValueAsString(result), null);
    when(authoring.find(COURSE, AuthoringJobKind.GOLDEN_SET_PROPOSAL, done.id())).thenReturn(Optional.of(done));

    assertThat(controller(authoring).get(COURSE, failed.id()).error()).isEqualTo("INVALID_MODEL_OUTPUT");
    assertThat(controller(authoring).get(COURSE, done.id()).items().get(0).challengeContext()
        .has("external_challenge_id")).isFalse();
  }

  @Test
  void withTheAssistantOffTheAssistedPathIsNotAvailable() {
    var off = controller(null);

    assertThatThrownBy(() -> off.propose(COURSE, null, assisted(2))).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> off.get(COURSE, UUID.randomUUID())).isInstanceOf(ResponseStatusException.class);
    assertThatThrownBy(() -> new SyntheticGoldenSetController(templates, auth, courses).get(COURSE, UUID.randomUUID()))
        .isInstanceOf(ResponseStatusException.class);
  }

  @Test
  void unknownProposalsAndIncompleteRequestsAreRejected() {
    when(authoring.find(any(), any(), any())).thenReturn(Optional.empty());
    var on = controller(authoring);

    assertThatThrownBy(() -> on.get(COURSE, UUID.randomUUID())).isInstanceOf(ResponseStatusException.class);
    var noContext = new SyntheticGoldenSetController.ProposeRequest(2, null, null, rubric());
    var nullDimension = new SyntheticGoldenSetController.ProposeRequest(2, null,
        new SyntheticGoldenSetController.ChallengeContext(null, "e"), Arrays.asList((RubricDimensionRequest) null));
    assertThatThrownBy(() -> on.propose(COURSE, null, noContext)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> on.propose(COURSE, null, nullDimension)).isInstanceOf(CodedException.class);
    verify(authoring, never()).submit(any(), any());
  }

  @Test
  void anUnreadableStoredResultIsAnInternalError() {
    var broken = job(AuthoringJobStatus.COMPLETED, "{roto", null);
    when(authoring.find(COURSE, AuthoringJobKind.GOLDEN_SET_PROPOSAL, broken.id())).thenReturn(Optional.of(broken));

    assertThatThrownBy(() -> controller(authoring).get(COURSE, broken.id())).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void withoutBodyItStillProposesTwoTemplates() {
    when(templates.propose(COURSE, 2)).thenReturn(
        new SyntheticGoldenSetProposalService.SyntheticProposalResult(UUID.randomUUID(), "COMPLETED", List.of()));

    assertThat(controller(authoring).propose(COURSE, null, null).getBody().state()).isEqualTo("COMPLETED");
    assertThat(controller(authoring).propose(COURSE, null, new SyntheticGoldenSetController.ProposeRequest(null))
        .getStatusCode().value()).isEqualTo(202);
  }
}
