package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredAttempt;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** C2: los cursos que esperan al motor de reglas se recorren por páginas en
 * orden de id contra la base real, así ningún curso queda sin revisar. */
class RulesEngineParkingIT extends AbstractIntegrationIT {
  private static final String REASON = "RULES_ENGINE_PENDING";

  @Autowired private DeferredEvaluationRepository deferred;
  @Autowired private ObjectMapper mapper;

  /** Cursos que creó cada prueba: se borra solo lo propio, no la cola entera. */
  private final List<UUID> created = new ArrayList<>();

  @BeforeEach
  void startWithoutCoursesWaitingForTheRules() {
    jdbc.update("DELETE FROM llm.deferred_evaluations WHERE last_reason = ?", REASON);
  }

  @AfterEach
  void removeWhatThisTestParked() {
    created.forEach(
        course -> jdbc.update("DELETE FROM llm.deferred_evaluations WHERE course_cohort_id = ?", course));
  }

  private void parkAttemptOf(UUID course, String reason) {
    created.add(course);
    deferred.park(
        new DeferredAttempt(
            UUID.randomUUID(),
            course,
            UUID.randomUUID(),
            UUID.randomUUID(),
            mapper.createArrayNode(),
            null),
        reason);
  }

  @Test
  void theParkedCoursesArePagedInIdOrderUntilTheLastOne() {
    // Ids con orden inequívoco: Java compara UUID con signo y Postgres sin signo.
    List<UUID> courses =
        Stream.of("1", "2", "3")
            .map(n -> UUID.fromString("00000000-0000-0000-0000-00000000000" + n))
            .toList();
    courses.forEach(course -> parkAttemptOf(course, REASON));
    parkAttemptOf(courses.get(0), REASON);
    parkAttemptOf(UUID.randomUUID(), "COURSE_BUDGET_EXHAUSTED");

    List<UUID> first = deferred.parkedCohortsAfter(REASON, null, 2);
    List<UUID> second = deferred.parkedCohortsAfter(REASON, first.get(1), 2);

    assertThat(first).containsExactly(courses.get(0), courses.get(1));
    assertThat(second).containsExactly(courses.get(2));
    assertThat(deferred.parkedCohortsAfter(REASON, courses.get(2), 2)).isEmpty();
  }

  @Test
  void wakingACourseReturnsOnlyItsRulesParkedAttemptsToTheQueue() {
    UUID course = UUID.randomUUID();
    parkAttemptOf(course, REASON);
    parkAttemptOf(course, REASON);

    assertThat(deferred.wakeParked(course, REASON)).isEqualTo(2);
    assertThat(deferred.parkedCohortsAfter(REASON, null, 10)).isEmpty();
  }

  @Test
  void closingACourseWithoutAiCompletesItsParkedAttemptsAndPurgesTheirTranscripts() {
    UUID course = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    parkAttemptOf(course, REASON);
    parkAttemptOf(course, REASON);
    parkAttemptOf(course, "COURSE_BUDGET_EXHAUSTED");
    parkAttemptOf(other, REASON);

    assertThat(deferred.completeParked(course, REASON)).isEqualTo(2);

    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM llm.deferred_evaluations WHERE course_cohort_id = ?"
                    + " AND state = 'COMPLETED' AND transcript IS NULL AND completed_at IS NOT NULL",
                Integer.class,
                course))
        .isEqualTo(2);
    assertThat(deferred.parkedCohortsAfter(REASON, null, 10)).containsExactly(other);
    // Lo que espera por otro motivo no se toca.
    assertThat(deferred.parkedCohortsAfter("COURSE_BUDGET_EXHAUSTED", null, 1000)).contains(course);
  }
}
