package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalAdoptionPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC de llm.course_institutional_adoption. */
@Repository
public class JdbcInstitutionalAdoptionRepository implements InstitutionalAdoptionPort {
  /** Decisión de aceptar. */
  private static final String ACCEPTED = "ACCEPTED";
  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC a la base propia del servicio */
  public JdbcInstitutionalAdoptionRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Decision> find(UUID courseId, UUID rubricVersionId) {
    return jdbc.query("select decision, decided_by_user_id, decided_at from llm.course_institutional_adoption"
        + " where course_id = ? and rubric_version_id = ?",
        (rs, row) -> new Decision(rubricVersionId, ACCEPTED.equals(rs.getString("decision")),
            rs.getObject("decided_by_user_id", UUID.class), rs.getTimestamp("decided_at").toInstant()),
        courseId, rubricVersionId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public void save(UUID courseId, Decision decision) {
    // La organización sale del registro del curso: un curso sin dueño conocido
    // no decide, y lo dice con el 404 de siempre en vez de romper la restricción.
    UUID organization = jdbc.queryForList(
        "select organization_id from llm.course_organizations where course_id = ?", UUID.class, courseId)
        .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("El curso no existe"));
    jdbc.update("insert into llm.course_institutional_adoption (course_id, rubric_version_id, decision,"
        + " decided_by_user_id, curso_cohorte_id, organization_id) values (?, ?, ?, ?, ?, ?)"
        + " on conflict (course_id, rubric_version_id)"
        + " do update set decision = excluded.decision, decided_by_user_id = excluded.decided_by_user_id,"
        + " decided_at = now()",
        courseId, decision.rubricVersionId(), decision.accepted() ? ACCEPTED : "REJECTED", decision.decidedBy(),
        courseId, organization);
  }
}
