package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Credencial elegida para cada turno del asistente. */
@Repository
public class AssistantTurnCredentialRepository implements AssistantTurnCredentialPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC */
  public AssistantTurnCredentialRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<TurnCredential> find(UUID organizationId, UUID studentId, String turnId) {
    return jdbc.query(
        "select turn_id,course_cohort_id,credential_scope,credential_id,provider,model_id,deployment_id,created_at"
            + " from llm.assistant_turn_credential where organization_id=? and student_id=? and turn_id=?",
        (rs, row) -> new TurnCredential(organizationId, rs.getString("turn_id"), studentId,
            rs.getObject("course_cohort_id", UUID.class), rs.getString("credential_scope"),
            rs.getObject("credential_id", UUID.class), rs.getString("provider"), rs.getString("model_id"),
            rs.getObject("deployment_id", UUID.class), rs.getTimestamp("created_at").toInstant()),
        organizationId, studentId, turnId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean insertIfAbsent(TurnCredential turn) {
    return jdbc.update(
        "insert into llm.assistant_turn_credential(organization_id,turn_id,student_id,course_cohort_id,"
            + "credential_scope,credential_id,provider,model_id,deployment_id,created_at)"
            + " values(?,?,?,?,?,?,?,?,?,?) on conflict (organization_id,student_id,turn_id) do nothing",
        turn.organizationId(), turn.turnId(), turn.studentId(), turn.courseId(), turn.credentialScope(),
        turn.credentialId(), turn.provider(), turn.modelId(), turn.deploymentId(),
        Timestamp.from(turn.createdAt())) > 0;
  }
}
