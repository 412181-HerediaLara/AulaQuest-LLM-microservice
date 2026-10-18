package ar.edu.utn.frc.tup.piv.fixtures.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.fixtures.application.port.out.CohortCatalogPort;
import ar.edu.utn.frc.tup.piv.fixtures.domain.model.CohortMembership;
import ar.edu.utn.frc.tup.piv.fixtures.domain.model.CohortRole;
import ar.edu.utn.frc.tup.piv.fixtures.domain.model.CohortSummary;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Adaptador JDBC sobre la base propia del simulador. */
@Component
public final class JdbcCohortCatalogAdapter implements CohortCatalogPort {

  /** Cohortes y rol del usuario. */
  private static final String SQL_COHORTS_FOR_USER = """
      SELECT cc.id, c.code, c.name AS course_name, cc.name AS cohort_name, cc.status, cm.role_code
        FROM cohort_membership cm
        JOIN course_cohort cc ON cc.id = cm.cohort_id
        JOIN course c ON c.id = cc.course_id
       WHERE cm.user_id = ?
       ORDER BY c.code, cc.name
      """;

  /** Membresía puntual de un usuario en una cohorte. */
  private static final String SQL_MEMBERSHIP = """
      SELECT cm.cohort_id, cm.user_id, cm.role_code, cc.status
        FROM cohort_membership cm
        JOIN course_cohort cc ON cc.id = cm.cohort_id
       WHERE cm.cohort_id = ? AND cm.user_id = ?
      """;

  /** Plantilla JDBC sobre la base propia. */
  private final JdbcTemplate jdbc;

  /**
   * @param jdbcParam plantilla JDBC sobre la base propia
   */
  public JdbcCohortCatalogAdapter(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<CohortSummary> findCohortsForUser(UUID userId) {
    return jdbc.query(SQL_COHORTS_FOR_USER, (rs, rowNum) -> new CohortSummary(
        rs.getObject("id", UUID.class),
        rs.getString("code"),
        rs.getString("course_name"),
        rs.getString("cohort_name"),
        rs.getString("status"),
        CohortRole.valueOf(rs.getString("role_code"))), userId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CohortMembership> findMembership(UUID cohortId, UUID userId) {
    return jdbc.query(SQL_MEMBERSHIP, (rs, rowNum) -> new CohortMembership(
        rs.getObject("cohort_id", UUID.class),
        rs.getObject("user_id", UUID.class),
        CohortRole.valueOf(rs.getString("role_code")),
        rs.getString("status")), cohortId, userId).stream().findFirst();
  }
}
