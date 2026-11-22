package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDoubtView;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationDetail;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubtState;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationState;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationDoubtPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherEvaluationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherEvaluationQueryPort.Criteria;
import ar.edu.utn.frc.tup.piv.llm.application.service.TeacherEvaluationQueryService.Filter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class TeacherEvaluationQueryServiceTest {
  private final TeacherEvaluationQueryPort queries = mock(TeacherEvaluationQueryPort.class);
  private final EvaluationDoubtPort doubts = mock(EvaluationDoubtPort.class);
  private final TeacherEvaluationQueryService service = new TeacherEvaluationQueryService(queries, doubts);
  private final UUID course = UUID.randomUUID();

  @Test
  void listPassesTheParsedFilterToThePort() {
    var page = new TeacherEvaluationPage(List.of(), 0, 1, 10);
    when(queries.list(course, new Criteria(TeacherEvaluationState.RUNNING, 10, 90), 1, 10))
        .thenReturn(page);

    assertThat(service.list(course, new Filter("RUNNING", 10, 90), 1, 10)).isSameAs(page);
  }

  @Test
  void listWithoutFiltersAcceptsTheBoundaries() {
    when(queries.list(course, new Criteria(null, 0, 100), 0, 100))
        .thenReturn(new TeacherEvaluationPage(List.of(), 0, 0, 100));

    service.list(course, new Filter(null, 0, 100), 0, 100);

    verify(queries).list(course, new Criteria(null, 0, 100), 0, 100);
  }

  @Test
  void invalidRequestsAreA400AndNeverReachThePort() {
    for (Filter bad :
        List.of(
            new Filter("COMPLETED", null, null),
            new Filter("published", null, null),
            new Filter(null, 80, 20),
            new Filter(null, -1, null),
            new Filter(null, null, 101))) {
      assertBadRequest(() -> service.list(course, bad, 0, 20));
    }
    for (int[] bad : new int[][] {{-1, 20}, {0, 0}, {0, 101}}) {
      assertBadRequest(() -> service.list(course, new Filter(null, null, null), bad[0], bad[1]));
      assertBadRequest(() -> service.detail(course, UUID.randomUUID(), bad[0], bad[1]));
    }
    verifyNoInteractions(queries);
  }

  @Test
  void detailOfAMissingAttemptIsA404() {
    UUID attempt = UUID.randomUUID();
    when(queries.detail(any(), any(), anyInt(), anyInt())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.detail(course, attempt, 0, 20))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.NOT_FOUND);
              assertThat(e.getMessage()).isEqualTo(TeacherEvaluationQueryService.NOT_FOUND);
              assertThat(e.code()).isEqualTo("LLM_EVALUATION_NOT_FOUND");
              assertThat(e.params()).containsEntry("attemptId", attempt.toString());
            });
  }

  private static void assertBadRequest(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.BAD_REQUEST));
  }

  private static TeacherEvaluationSummary summary(UUID attempt) {
    return new TeacherEvaluationSummary(
        attempt, UUID.randomUUID(), TeacherEvaluationState.PUBLISHED,
        java.time.Instant.parse("2026-11-18T10:00:00Z"),
        new TeacherEvaluationSummary.Outcome(70, null, List.of()),
        new TeacherEvaluationSummary.Deferral(null, null));
  }

  private static AiDoubtView doubtView() {
    return new AiDoubtView(
        EvaluationDoubtState.UNDER_REVIEW,
        List.of(new AiDoubtView.Repetition(40, java.util.Map.of("clarity", 30)),
            new AiDoubtView.Repetition(80, java.util.Map.of("clarity", 85))),
        List.of("clarity"), java.time.Instant.parse("2026-11-19T06:00:00Z"), null);
  }

  @Test
  void theDoubtFilterIsParsedAndReachesThePort() {
    var page = new TeacherEvaluationPage(List.of(), 0, 0, 20);
    var criteria = new Criteria(null, null, null, EvaluationDoubtState.UNDER_REVIEW);
    when(queries.list(course, criteria, 0, 20)).thenReturn(page);

    assertThat(service.list(course, new Filter(null, null, null, "UNDER_REVIEW"), 0, 20)).isSameAs(page);
  }

  @Test
  void anUnknownDoubtStateIsA400() {
    assertBadRequest(() -> service.list(course, new Filter(null, null, null, "under_review"), 0, 20));
    verify(queries, never()).list(any(), any(), anyInt(), anyInt());
  }

  @Test
  void eachRowGetsItsOwnDoubtAndRowsWithoutOneStayAsTheyWere() {
    UUID held = UUID.randomUUID();
    UUID plain = UUID.randomUUID();
    when(queries.list(course, new Criteria(null, null, null), 0, 20))
        .thenReturn(new TeacherEvaluationPage(List.of(summary(held), summary(plain)), 2, 0, 20));
    when(doubts.viewsByAttempts(List.of(held, plain))).thenReturn(java.util.Map.of(held, doubtView()));

    var page = service.list(course, new Filter(null, null, null), 0, 20);

    assertThat(page.items().get(0).outcome().aiDoubt().state()).isEqualTo(EvaluationDoubtState.UNDER_REVIEW);
    assertThat(page.items().get(1).outcome().aiDoubt()).isNull();
    assertThat(page.total()).isEqualTo(2);
  }

  @Test
  void theDetailCarriesTheDoubtOfItsAttempt() {
    UUID attempt = UUID.randomUUID();
    var detail = new TeacherEvaluationDetail(
        new TeacherEvaluationDetail.Header(
            attempt, course, UUID.randomUUID(), TeacherEvaluationState.PUBLISHED,
            java.time.Instant.parse("2026-11-18T10:00:00Z"), null),
        new TeacherEvaluationDetail.Outcome(70, null, null, null),
        new TeacherEvaluationDetail.Versions(null, null, null, null, null, null),
        new TeacherEvaluationDetail.Deferral(null, null, null),
        new TeacherEvaluationDetail.Transcript(List.of(), 0, 0, 20),
        List.of());
    when(queries.detail(course, attempt, 0, 20)).thenReturn(Optional.of(detail));
    when(doubts.viewsByAttempts(List.of(attempt))).thenReturn(java.util.Map.of(attempt, doubtView()));

    assertThat(service.detail(course, attempt, 0, 20).outcome().aiDoubt().disagreeingDimensions())
        .containsExactly("clarity");
  }
}
