package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.IncidentAffectedCoursesPort;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Reads the affected course/cohort scope from llm-service's own queue. */
@Repository
public class IncidentAffectedCoursesRepository implements IncidentAffectedCoursesPort {

  /** JDBC access to llm-service persistence. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam JDBC access to llm-service persistence */
  public IncidentAffectedCoursesRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<UUID> findAffectedCourses(UUID incidentId) {
    Objects.requireNonNull(incidentId, "incidentId");
    return jdbc.query("""
        select distinct course_cohort_id
          from llm.deferred_evaluations
         where incident_id = ?
         order by course_cohort_id
        """, (rs, row) -> rs.getObject("course_cohort_id", UUID.class), incidentId);
  }
}
