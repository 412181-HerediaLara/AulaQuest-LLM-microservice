package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/** V91 contra la base real: la bolsa y las asignaciones son append-only, así
 * que el historial del dinero no se puede reescribir ni borrar. */
class CourseBudgetAppendOnlyIT extends AbstractIntegrationIT {

  @Test
  void aBudgetVersionCannotBeChangedOrDeleted() {
    UUID course = UUID.randomUUID();
    jdbc.update(
        "insert into llm.course_ai_budget (course_cohort_id, version, total_usd, created_by)"
            + " values (?, 1, 10.0000, ?)",
        course,
        UUID.randomUUID());

    assertThatThrownBy(
            () ->
                jdbc.update(
                    "update llm.course_ai_budget set total_usd = 99 where course_cohort_id = ?",
                    course))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.update("delete from llm.course_ai_budget where course_cohort_id = ?", course))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void anAllocationCannotBeChangedOrDeleted() {
    UUID course = UUID.randomUUID();
    jdbc.update(
        "insert into llm.student_ai_allocation (course_cohort_id, student_id, allocated_usd,"
            + " source, idempotency_key, created_by) values (?, ?, 2.0000, 'PROFESSOR_ASSIGNMENT',"
            + " ?, ?)",
        course,
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID());

    assertThatThrownBy(
            () ->
                jdbc.update(
                    "update llm.student_ai_allocation set allocated_usd = 99"
                        + " where course_cohort_id = ?",
                    course))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "delete from llm.student_ai_allocation where course_cohort_id = ?", course))
        .isInstanceOf(DataAccessException.class);
  }
}
