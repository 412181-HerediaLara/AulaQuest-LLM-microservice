package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.AppealPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.AppealStatus;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationAppeal;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationAppealPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PublishedEvaluationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAppealService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class EvaluationAppealServiceTest {
  private static final Instant PUBLISHED_AT = Instant.parse("2026-10-01T10:00:00Z");
  private static final int WINDOW_DAYS = 14;

  private final PublishedEvaluationQueryPort published = mock(PublishedEvaluationQueryPort.class);
  private final EvaluationAppealPort appeals = mock(EvaluationAppealPort.class);
  private final UUID attemptId = UUID.randomUUID();
  private final UUID learnerId = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID evaluationId = UUID.randomUUID();

  private EvaluationAppealService serviceAt(String now) {
    return new EvaluationAppealService(
        published, appeals, Clock.fixed(Instant.parse(now), ZoneOffset.UTC), WINDOW_DAYS);
  }

  private void storedEvaluation() {
    var evaluation =
        new PublishedEvaluationAttempt(evaluationId, learnerId, course, PUBLISHED_AT);
    when(published.findPublishedByAttempt(attemptId)).thenReturn(Optional.of(evaluation));
  }

  private static void assertStatus(Runnable action, HttpStatus expected) {
    assertThatThrownBy(action::run)
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(expected));
  }

  @Test
  void theLearnerAppealsItsOwnAttemptWithinTheWindow() {
    storedEvaluation();
    when(appeals.insert(any())).thenAnswer(call -> Optional.of(call.getArgument(0)));

    EvaluationAppeal appeal =
        serviceAt("2026-10-14T10:00:00Z").submit(attemptId, learnerId, "  No coincide  ");

    assertThat(appeal.reason()).isEqualTo("No coincide");
    assertThat(appeal.evaluationId()).isEqualTo(evaluationId);
    assertThat(appeal.owner().courseCohortId()).isEqualTo(course);
    assertThat(appeal.owner().learnerId()).isEqualTo(learnerId);
  }

  @Test
  void theWindowCountsFromThePublicationAndIsInclusive() {
    storedEvaluation();
    when(appeals.insert(any())).thenAnswer(call -> Optional.of(call.getArgument(0)));

    assertThat(serviceAt("2026-10-15T10:00:00Z").submit(attemptId, learnerId, "ok")).isNotNull();
    assertStatus(
        () -> serviceAt("2026-10-15T10:00:01Z").submit(attemptId, learnerId, "ok"),
        HttpStatus.UNPROCESSABLE_ENTITY);
  }

  @Test
  void aBlankOrTooLongReasonIsA400AndNothingIsLookedUp() {
    for (String reason : new String[] {null, "", "   ", "x".repeat(2001)}) {
      assertStatus(
          () -> serviceAt("2026-10-02T10:00:00Z").submit(attemptId, learnerId, reason),
          HttpStatus.BAD_REQUEST);
    }
    verifyNoInteractions(published, appeals);
  }

  @Test
  void anotherLearnersOrAMissingAttemptIsTheSame404() {
    storedEvaluation();
    var service = serviceAt("2026-10-02T10:00:00Z");

    Throwable foreign = catchStatus(() -> service.submit(attemptId, UUID.randomUUID(), "ok"));
    Throwable missing = catchStatus(() -> service.submit(UUID.randomUUID(), learnerId, "ok"));

    assertThat(foreign).hasMessage(missing.getMessage());
    assertThat(LlmErrorCode.statusOf((CodedException) foreign)).isEqualTo(HttpStatus.NOT_FOUND);
  }

  @Test
  void aSecondAppealOnTheSameEvaluationIsA409() {
    storedEvaluation();
    when(appeals.insert(any())).thenReturn(Optional.empty());

    assertStatus(
        () -> serviceAt("2026-10-02T10:00:00Z").submit(attemptId, learnerId, "otra vez"),
        HttpStatus.CONFLICT);
  }

  @Test
  void listingValidatesPagingAndStatusAndPassesTheFilterDown() {
    var page = new AppealPage(List.of(), 0, 1, 5);
    when(appeals.list(course, AppealStatus.OPEN, 1, 5)).thenReturn(page);
    var service = serviceAt("2026-10-02T10:00:00Z");

    assertThat(service.list(course, "OPEN", 1, 5)).isSameAs(page);
    verify(appeals).list(course, AppealStatus.OPEN, 1, 5);
    assertStatus(() -> service.list(course, "OPEN", -1, 5), HttpStatus.BAD_REQUEST);
    assertStatus(() -> service.list(course, "OPEN", 0, 0), HttpStatus.BAD_REQUEST);
    assertStatus(() -> service.list(course, "OPEN", 0, 101), HttpStatus.BAD_REQUEST);
    assertStatus(() -> service.list(course, "CLOSED", 0, 5), HttpStatus.BAD_REQUEST);
  }

  @Test
  void listingWithoutStatusAsksForAllOfThem() {
    var page = new AppealPage(List.of(), 0, 0, 20);
    when(appeals.list(course, null, 0, 20)).thenReturn(page);

    assertThat(serviceAt("2026-10-02T10:00:00Z").list(course, null, 0, 20)).isSameAs(page);
  }

  @Test
  void everyFailureCarriesItsCatalogCodeAndParams() {
    storedEvaluation();
    var late = serviceAt("2026-10-15T10:00:01Z");
    when(appeals.insert(any())).thenReturn(Optional.empty());
    var onTime = serviceAt("2026-10-02T10:00:00Z");

    assertThat(catchStatus(() -> late.submit(attemptId, learnerId, "ok")))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(e.code()).isEqualTo("LLM_APPEAL_WINDOW_EXPIRED");
              assertThat(e.params()).containsEntry("windowDays", 14L);
            });
    assertThat(catchStatus(() -> onTime.submit(UUID.randomUUID(), learnerId, "ok")))
        .isInstanceOfSatisfying(
            CodedException.class, e -> assertThat(e.code()).isEqualTo("LLM_EVALUATION_NOT_FOUND"));
    assertThat(catchStatus(() -> onTime.submit(attemptId, learnerId, "ok")))
        .isInstanceOfSatisfying(
            CodedException.class, e -> assertThat(e.code()).isEqualTo("LLM_APPEAL_ALREADY_EXISTS"));
    assertThat(catchStatus(() -> onTime.list(course, "OPEN", 0, 101)))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(e.code()).isEqualTo("VALIDATION_ERROR");
              assertThat(e.errors()).extracting(error -> error.get("field")).containsExactly("size");
            });
  }

  private static Throwable catchStatus(Runnable action) {
    try {
      action.run();
    } catch (CodedException e) {
      return e;
    }
    throw new AssertionError("Se esperaba un CodedException");
  }
}
