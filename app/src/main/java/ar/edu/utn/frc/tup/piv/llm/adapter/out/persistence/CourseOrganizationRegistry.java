package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Records which organization owns each course cohort. The owner always comes
 * from a verification against Cursos (or a registry row written after that
 * verification); a request or event never becomes the owner by naming it. */
@Repository
public class CourseOrganizationRegistry implements ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort {

  /** JDBC access to the service database. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam JDBC template of the service datasource */
  public CourseOrganizationRegistry(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /**
   * Finds the owning organization of a course cohort.
   *
   * @param courseId course cohort identifier
   * @return the owner, or empty when the course was never seen
   */
  @Override
  public Optional<UUID> find(UUID courseId) {
    return jdbc.query(
            "select organization_id from llm.course_organizations where course_id = ?",
            (rs, row) -> rs.getObject("organization_id", UUID.class),
            courseId)
        .stream()
        .findFirst();
  }

  /**
   * Binds a course to an organization on first sight; a concurrent claim keeps
   * the first owner.
   *
   * @param courseId course cohort identifier
   * @param organizationId organization claiming the course
   * @return the organization that owns the course after the claim
   */
  public UUID claim(UUID courseId, UUID organizationId) {
    jdbc.update(
        "insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
            + " on conflict (course_id) do nothing",
        courseId,
        organizationId);
    return find(courseId).orElse(organizationId);
  }
}
