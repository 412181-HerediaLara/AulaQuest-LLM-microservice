package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.assertWriteForbidden;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.readOnlyTeacher;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.EvaluationPromptDraftRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricDimensionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricDimensionRequest.AnchorRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricDimensionRequest.AnchorsRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DraftWarning;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PromptDraftResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

/** El docente pide el prompt detallado (202) y lo consulta por id. */
class EvaluationPromptDraftControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null);

  private final ObjectMapper mapper = new ObjectMapper();
  private final EvaluatorAuthoringService service = mock(EvaluatorAuthoringService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final EvaluationPromptDraftController controller =
      new EvaluationPromptDraftController(service, auth, courses, mapper);

  EvaluationPromptDraftControllerTest() {
    when(auth.requirePermittedUserOrService()).thenReturn(ACTOR);
  }

  private static RubricDimensionRequest dimension(String key, int weight) {
    var anchor = new AnchorRequest("conducta", 50, null);
    return new RubricDimensionRequest(key, "Nombre", BigDecimal.valueOf(weight), "Qué evalúa",
        new AnchorsRequest(anchor, anchor, anchor));
  }

  private static AuthoringJob job(AuthoringJobStatus status, String result, String failure) {
    return new AuthoringJob(UUID.randomUUID(), new AuthoringJob.Owner(COURSE, null), AuthoringJobKind.PROMPT_DRAFT,
        status, 1, new AuthoringJob.Payload(null, result, failure));
  }

  @Test
  void aTeacherRequestsADraftAndGetsTheJobId() {
    var queued = job(AuthoringJobStatus.QUEUED, null, null);
    when(service.submit(any(), any())).thenReturn(queued);
    UUID key = UUID.randomUUID();

    var response = controller.request(COURSE, key, new EvaluationPromptDraftRequest("Evaluá", List.of(dimension("a", 100))));

    assertThat(response.getStatusCode().value()).isEqualTo(202);
    assertThat(response.getBody().id()).isEqualTo(queued.id());
    assertThat(response.getBody().state()).isEqualTo("QUEUED");
    assertThat(response.getBody().result()).isNull();
    verify(courses).requireCourseMutation(COURSE, ACTOR);
  }

  @Test
  void aCompletedDraftShowsThePromptAndAFailedOneItsCode() throws Exception {
    String result = mapper.writeValueAsString(
        new PromptDraftResult("Evaluá así", List.of(new DraftWarning("AMBIGUITY", "m")), "v1", "fake"));
    var done = job(AuthoringJobStatus.COMPLETED, result, null);
    when(service.find(COURSE, AuthoringJobKind.PROMPT_DRAFT, done.id())).thenReturn(Optional.of(done));
    var failed = job(AuthoringJobStatus.FAILED, null, "BUDGET_EXHAUSTED");
    when(service.find(COURSE, AuthoringJobKind.PROMPT_DRAFT, failed.id())).thenReturn(Optional.of(failed));

    var draft = controller.get(COURSE, done.id());
    assertThat(draft.result().detailedPrompt()).isEqualTo("Evaluá así");
    assertThat(draft.result().warnings()).extracting(w -> w.type()).containsExactly("AMBIGUITY");
    assertThat(mapper.writeValueAsString(draft)).contains("\"detailed_prompt\"").contains("\"generator_version\"")
        .doesNotContain("\"error\"");
    assertThat(controller.get(COURSE, failed.id()).error()).isEqualTo("BUDGET_EXHAUSTED");
  }

  @Test
  void anUnknownDraftIsNotFound() {
    when(service.find(any(), any(), any())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.get(COURSE, UUID.randomUUID()))
        .isInstanceOf(ResponseStatusException.class).hasMessageContaining("404");
  }

  @Test
  void weightsThatDoNotTotalOneHundredAnswerTheRubricWeightsCode() {
    var anchors = new AnchorsRequest(new AnchorRequest("bajo", 20, null), new AnchorRequest("medio", 50, null),
        new AnchorRequest("alto", 90, null));
    var half = new RubricDimensionRequest("a", "n", BigDecimal.valueOf(50), "d", anchors);

    assertThatThrownBy(() -> controller.request(COURSE, null, new EvaluationPromptDraftRequest("p", List.of(half))))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("LLM_RUBRIC_WEIGHTS_INVALID");
          assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(422);
        });
    verify(service, never()).submit(any(), any());
  }

  @Test
  void aMalformedRubricIsRejectedBeforeEnqueueing() {
    var noAnchors = new RubricDimensionRequest("a", "n", BigDecimal.valueOf(100), "d", null);
    var badAnchor = new RubricDimensionRequest("a", "n", BigDecimal.valueOf(100), "d",
        new AnchorsRequest(null, null, null));
    var noScore = new RubricDimensionRequest("a", "n", BigDecimal.valueOf(100), "d",
        new AnchorsRequest(new AnchorRequest("c", null, null), null, null));

    for (var request : List.of(new EvaluationPromptDraftRequest("p", null),
        new EvaluationPromptDraftRequest("p", Arrays.asList((RubricDimensionRequest) null)),
        new EvaluationPromptDraftRequest("p", List.of(noAnchors)),
        new EvaluationPromptDraftRequest("p", List.of(badAnchor)),
        new EvaluationPromptDraftRequest("p", List.of(noScore)))) {
      assertThatThrownBy(() -> controller.request(COURSE, null, request)).isInstanceOf(CodedException.class);
    }
    verify(service, never()).submit(any(), any());
  }

  @Test
  void aReadOnlyTeacherCannotRequestDrafts() {
    var readOnly = new EvaluationPromptDraftController(service, auth, readOnlyTeacher(), mapper);

    assertWriteForbidden(() -> readOnly.request(COURSE, null,
        new EvaluationPromptDraftRequest("Evaluá", List.of(dimension("a", 100)))));
    verify(service, never()).submit(any(), any());
  }

  @Test
  void anUnreadableStoredResultIsAnInternalError() {
    var broken = job(AuthoringJobStatus.COMPLETED, "{roto", null);
    when(service.find(COURSE, AuthoringJobKind.PROMPT_DRAFT, broken.id())).thenReturn(Optional.of(broken));

    assertThatThrownBy(() -> controller.get(COURSE, broken.id())).isInstanceOf(IllegalStateException.class);
  }
}
