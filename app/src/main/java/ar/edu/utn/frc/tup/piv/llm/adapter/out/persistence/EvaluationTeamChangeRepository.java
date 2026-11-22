package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationTeamChangePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC de los cursos con calibración vigente afectados por un cambio del equipo. */
@Repository
public class EvaluationTeamChangeRepository implements EvaluationTeamChangePort {
  /** Cursos de la organización con calibración vigente y que siguen la global. */
  private static final String FOLLOWING_GLOBAL = "select a.course_id from llm.active_calibrations a"
      + " where exists (select 1 from llm.course_organizations org"
      + " where org.course_id = a.course_id and org.organization_id = ?)"
      + " and not exists (select 1 from llm.course_function_model_config c"
      + " where c.course_cohort_id = a.course_id and c.function = ?) order by a.course_id";
  /** Desafíos del curso con calibración asignada. */
  private static final String CHALLENGES = "select challenge_id from llm.challenge_calibration_assignments"
      + " where course_id = ? order by challenge_id";

  /** Docentes que calibraron los desafíos del curso, sin repetir. */
  private static final String CHALLENGE_TEACHERS = "select distinct r.created_by_user_id"
      + " from llm.challenge_calibration_assignments a"
      + " join llm.calibration_runs r on r.id = a.calibration_run_id"
      + " where a.course_id = ? order by r.created_by_user_id";

  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;
  /** Organización del admin que cambia el equipo. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam acceso JDBC a la base propia del servicio
   * @param organizationsParam organización del request */
  public EvaluationTeamChangeRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Affected> forCourse(UUID courseId) {
    Integer active = jdbc.queryForObject("select count(*) from llm.active_calibrations where course_id = ?",
        Integer.class, courseId);
    return active != null && active > 0 ? Optional.of(affected(courseId)) : Optional.empty();
  }

  /** {@inheritDoc} */
  @Override
  public List<Affected> followingGlobal(String function) {
    UUID organization = organizations.organizationFilter();
    return jdbc.queryForList(FOLLOWING_GLOBAL, UUID.class, organization, function).stream()
        .map(this::affected).toList();
  }

  private Affected affected(UUID courseId) {
    return new Affected(
        courseId,
        jdbc.queryForList(CHALLENGES, UUID.class, courseId),
        jdbc.queryForList(CHALLENGE_TEACHERS, UUID.class, courseId));
  }
}
