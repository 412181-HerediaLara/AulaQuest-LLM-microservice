package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookTurnPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookTurnPort.Status;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Una pregunta cancelada no se procesa; cancelar es idempotente salvo si la
 * pregunta ya terminó, y cada caso responde con su propio código. */
class NotebookTurnServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req", null);

  private final NotebookTurnPort turns = mock(NotebookTurnPort.class);
  private final NotebookTurnService service = new NotebookTurnService(turns);

  private static void assertCode(Throwable thrown, String code) {
    assertThat(thrown).isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code()).isEqualTo(code));
  }

  @Test
  void aQuestionThatStartsNormallyIsLetThrough() {
    when(turns.begin(COURSE, STUDENT, KEY)).thenReturn(Status.RUNNING);

    assertThatCode(() -> service.begin(COURSE, ACTOR, KEY)).doesNotThrowAnyException();
  }

  @Test
  void aQuestionAlreadyCancelledIsNotProcessedAgainWithTheSameKey() {
    when(turns.begin(COURSE, STUDENT, KEY)).thenReturn(Status.CANCELLED);

    assertThatThrownBy(() -> service.begin(COURSE, ACTOR, KEY))
        .satisfies(thrown -> assertCode(thrown, CatalogCodes.LLM_NOTEBOOK_TURN_CANCELLED));
  }

  @Test
  void theCheckpointCutsAQuestionThatWasCancelledAndOnlyThatOne() {
    when(turns.isCancelled(COURSE, STUDENT, KEY)).thenReturn(true);

    assertThatThrownBy(() -> service.checkpoint(COURSE, STUDENT, KEY))
        .satisfies(thrown -> assertCode(thrown, CatalogCodes.LLM_NOTEBOOK_TURN_CANCELLED));
    assertThatCode(() -> service.checkpoint(COURSE, STUDENT, UUID.randomUUID())).doesNotThrowAnyException();
  }

  @Test
  void completingTellsWhetherTheStudentCancelledFirst() {
    when(turns.complete(COURSE, STUDENT, KEY)).thenReturn(true);

    assertThat(service.complete(COURSE, STUDENT, KEY)).isTrue();
    assertThat(service.complete(COURSE, STUDENT, UUID.randomUUID())).isFalse();
  }

  @Test
  void cancellingARunningOrAlreadyCancelledQuestionSucceedsAndOneThatFinishedIsAConflict() {
    when(turns.cancel(COURSE, STUDENT, KEY)).thenReturn(Status.CANCELLED);
    UUID finished = UUID.randomUUID();
    when(turns.cancel(COURSE, STUDENT, finished)).thenReturn(Status.DONE);

    assertThatCode(() -> service.cancel(COURSE, ACTOR, KEY)).doesNotThrowAnyException();
    assertThatThrownBy(() -> service.cancel(COURSE, ACTOR, finished))
        .satisfies(thrown -> assertCode(thrown, CatalogCodes.LLM_NOTEBOOK_TURN_ALREADY_COMPLETED));
  }

  @Test
  void aQuestionAlreadyClaimedIsA409AndOneFreeIsTakenAndReleasable() {
    var lease = java.time.Duration.ofSeconds(90);
    when(turns.claim(COURSE, STUDENT, KEY, lease)).thenReturn(true, false);

    assertThatCode(() -> service.claim(COURSE, STUDENT, KEY, lease)).doesNotThrowAnyException();
    assertThatThrownBy(() -> service.claim(COURSE, STUDENT, KEY, lease))
        .isInstanceOfSatisfying(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class,
            e -> org.assertj.core.api.Assertions.assertThat(e.code()).isEqualTo("LLM_NOTEBOOK_TURN_IN_PROGRESS"));
    service.release(COURSE, STUDENT, KEY);
    org.mockito.Mockito.verify(turns).release(COURSE, STUDENT, KEY);
  }
}
