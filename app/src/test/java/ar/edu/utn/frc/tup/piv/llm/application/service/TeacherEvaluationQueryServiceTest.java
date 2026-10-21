package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationState;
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
  private final TeacherEvaluationQueryService service = new TeacherEvaluationQueryService(queries);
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
}
