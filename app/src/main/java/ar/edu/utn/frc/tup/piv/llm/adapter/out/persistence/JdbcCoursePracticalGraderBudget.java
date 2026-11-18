package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CoursePracticalGraderBudgetPort;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC of {@code llm.course_practical_grader_budget}. */
@Repository
public class JdbcCoursePracticalGraderBudget implements CoursePracticalGraderBudgetPort {
  /** JDBC access to the service database. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam JDBC template */
  public JdbcCoursePracticalGraderBudget(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CourseCap> find(UUID organizationId, UUID courseId) {
    return jdbc.query("select cap_usd, window_days from llm.course_practical_grader_budget"
        + " where organization_id = ? and course_cohort_id = ?",
        (rs, row) -> new CourseCap(rs.getBigDecimal("cap_usd"), rs.getInt("window_days")), organizationId, courseId)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public void put(UUID organizationId, UUID courseId, CourseCap cap, UUID actor, Instant at) {
    jdbc.update("insert into llm.course_practical_grader_budget (course_cohort_id, organization_id, cap_usd,"
        + " window_days, updated_by_user_id, updated_at) values (?, ?, ?, ?, ?, ?)"
        + " on conflict (organization_id, course_cohort_id) do update set cap_usd = excluded.cap_usd,"
        + " window_days = excluded.window_days, updated_by_user_id = excluded.updated_by_user_id,"
        + " updated_at = excluded.updated_at", courseId, organizationId, cap.capUsd(), cap.windowDays(),
        actor, Timestamp.from(at));
  }

  /** {@inheritDoc} */
  @Override
  public boolean delete(UUID organizationId, UUID courseId) {
    return jdbc.update("delete from llm.course_practical_grader_budget where organization_id = ?"
        + " and course_cohort_id = ?", organizationId, courseId) > 0;
  }
}
