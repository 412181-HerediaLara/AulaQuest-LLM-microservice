package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookTurnPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookTurnPort.Status;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Estado de las preguntas del cuaderno (V282) con Postgres real: cancelar y
 * terminar compiten por la misma fila y gana una sola, una cancelación que
 * llega antes que la pregunta queda registrada, y cada alumno ve lo suyo. */
@DisplayName("Cancelar una pregunta del cuaderno")
class NotebookTurnsIT extends AbstractIntegrationIT {
  @Autowired NotebookTurnPort turns;
  @Autowired NotebookSourcePort sources;
  @Autowired JdbcTemplate jdbc;

  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();

  private String status(UUID key) {
    return jdbc.queryForObject("select status from llm.notebook_turns where course_cohort_id = ? and learner_id = ?"
        + " and request_key = ?", String.class, course, student, key);
  }

  @Test
  void aQuestionThatStartsRunsAndFinishingMarksItDone() {
    UUID key = UUID.randomUUID();

    assertThat(turns.begin(course, student, key)).isEqualTo(Status.RUNNING);
    assertThat(turns.isCancelled(course, student, key)).isFalse();
    assertThat(turns.complete(course, student, key)).isTrue();

    assertThat(status(key)).isEqualTo("DONE");
  }

  @Test
  void cancellingARunningQuestionWinsOverFinishingAndRepeatingItChangesNothing() {
    UUID key = UUID.randomUUID();
    turns.begin(course, student, key);

    assertThat(turns.cancel(course, student, key)).isEqualTo(Status.CANCELLED);
    assertThat(turns.cancel(course, student, key)).isEqualTo(Status.CANCELLED);

    assertThat(turns.isCancelled(course, student, key)).isTrue();
    assertThat(turns.complete(course, student, key)).isFalse();
    assertThat(status(key)).isEqualTo("CANCELLED");
  }

  @Test
  void cancellingAFinishedQuestionIsTooLate() {
    UUID key = UUID.randomUUID();
    turns.begin(course, student, key);
    turns.complete(course, student, key);

    assertThat(turns.cancel(course, student, key)).isEqualTo(Status.DONE);
    assertThat(status(key)).isEqualTo("DONE");
  }

  @Test
  void aCancellationThatArrivesBeforeTheQuestionIsRecordedAndTheQuestionIsNotProcessed() {
    UUID key = UUID.randomUUID();

    assertThat(turns.cancel(course, student, key)).isEqualTo(Status.CANCELLED);

    assertThat(turns.begin(course, student, key)).isEqualTo(Status.CANCELLED);
    assertThat(turns.begin(course, student, key)).isEqualTo(Status.CANCELLED);
    assertThat(status(key)).isEqualTo("CANCELLED");
  }

  @Test
  void aFinishedKeyStartsAgainWhenItsChatWasClearedButACancelledOneNever() {
    UUID finished = UUID.randomUUID();
    UUID cancelled = UUID.randomUUID();
    turns.begin(course, student, finished);
    turns.complete(course, student, finished);
    turns.cancel(course, student, cancelled);

    assertThat(turns.begin(course, student, finished)).isEqualTo(Status.RUNNING);
    assertThat(status(finished)).isEqualTo("RUNNING");
    assertThat(turns.begin(course, student, cancelled)).isEqualTo(Status.CANCELLED);
  }

  @Test
  void aQuestionIsOnlyOfItsStudentAndCourse() {
    UUID key = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    turns.begin(course, student, key);

    assertThat(turns.isCancelled(course, other, key)).isFalse();
    assertThat(turns.cancel(course, other, key)).isEqualTo(Status.CANCELLED);
    assertThat(turns.isCancelled(course, student, key)).isFalse();
    assertThat(turns.isCancelled(UUID.randomUUID(), student, key)).isFalse();
    assertThat(turns.complete(course, student, key)).isTrue();
  }

  @Test
  void rowsOlderThanADayAreCleanedWhenANewQuestionStarts() {
    UUID old = UUID.randomUUID();
    jdbc.update("insert into llm.notebook_turns (organization_id, course_cohort_id, learner_id, request_key, status,"
        + " created_at) values (?, ?, ?, ?, 'RUNNING', now() - interval '2 days')", TestOrganization.ID, course,
        student, old);

    turns.begin(course, student, UUID.randomUUID());

    assertThat(jdbc.queryForObject("select count(*) from llm.notebook_turns where request_key = ?", Integer.class, old))
        .isZero();
  }

  @Test
  void archivingTheCohortDeletesItsTurns() {
    turns.begin(course, student, UUID.randomUUID());
    UUID otherCourse = UUID.randomUUID();
    turns.begin(otherCourse, student, UUID.randomUUID());

    sources.deleteByCohort(course);

    assertThat(jdbc.queryForObject("select count(*) from llm.notebook_turns where course_cohort_id = ?",
        Integer.class, course)).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.notebook_turns where course_cohort_id = ?",
        Integer.class, otherCourse)).isEqualTo(1);
  }

  @Test
  void cancellingAndFinishingAtTheSameTimeAlwaysHaveASingleWinner() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      for (int round = 0; round < 25; round++) {
        UUID key = UUID.randomUUID();
        turns.begin(course, student, key);
        CountDownLatch start = new CountDownLatch(1);
        // La organización se fija por hilo: el hilo del test no se la presta a los del pool.
        Future<Boolean> finish = pool.submit(() -> {
          try (var ignored = organizationScope.bindOrganization(TestOrganization.ID)) {
            start.await();
            return turns.complete(course, student, key);
          }
        });
        Future<Status> cancel = pool.submit(() -> {
          try (var ignored = organizationScope.bindOrganization(TestOrganization.ID)) {
            start.await();
            return turns.cancel(course, student, key);
          }
        });
        start.countDown();

        boolean finished = result(finish);
        Status cancelled = result(cancel);

        // Gana terminar (y cancelar llega tarde) o gana cancelar (y no se guarda): nunca las dos.
        assertThat(finished ? Status.DONE : Status.CANCELLED).isEqualTo(cancelled);
        assertThat(status(key)).isEqualTo(finished ? "DONE" : "CANCELLED");
      }
    } finally {
      pool.shutdownNow();
    }
  }

  private static <T> T result(Future<T> future) throws InterruptedException, ExecutionException {
    return future.get();
  }
}
