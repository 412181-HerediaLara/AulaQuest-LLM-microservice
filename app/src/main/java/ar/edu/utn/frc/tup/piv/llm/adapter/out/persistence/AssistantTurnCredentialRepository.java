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
  public void lockTurn(UUID organizationId, UUID studentId, UUID attemptId, String turnId) {
    String identity = organizationId + "|" + studentId + "|" + attemptId + "|" + turnId;
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { }, identity);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<TurnCredential> find(UUID organizationId, UUID studentId, UUID attemptId, String turnId) {
    return jdbc.query(
        "select turn_id,course_cohort_id,credential_scope,credential_id,provider,model_id,deployment_id,created_at,"
            + "secret_version,key_role,next_turn_source,skipped_keys::text as skipped_keys"
            + " from llm.assistant_turn_credential where organization_id=? and student_id=?"
            + " and attempt_id is not distinct from ?::uuid and turn_id=?",
        (rs, row) -> new TurnCredential(organizationId, rs.getString("turn_id"), studentId,
            rs.getObject("course_cohort_id", UUID.class), rs.getString("credential_scope"),
            rs.getObject("credential_id", UUID.class), rs.getString("provider"), rs.getString("model_id"),
            rs.getObject("deployment_id", UUID.class), rs.getTimestamp("created_at").toInstant(), attemptId,
            rs.getObject("secret_version", Integer.class), rs.getString("key_role"),
            rs.getString("next_turn_source"), rs.getString("skipped_keys")),
        organizationId, studentId, attemptId, turnId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean insertIfAbsent(TurnCredential turn) {
    return jdbc.update(
        "insert into llm.assistant_turn_credential(organization_id,turn_id,student_id,course_cohort_id,"
            + "credential_scope,credential_id,provider,model_id,deployment_id,created_at,attempt_id,"
            + "secret_version,key_role,next_turn_source,skipped_keys)"
            + " values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb) on conflict do nothing",
        turn.organizationId(), turn.turnId(), turn.studentId(), turn.courseId(), turn.credentialScope(),
        turn.credentialId(), turn.provider(), turn.modelId(), turn.deploymentId(),
        Timestamp.from(turn.createdAt()), turn.attemptId(), turn.secretVersion(), turn.keyRole(),
        turn.nextTurnSource(), turn.skippedKeys()) > 0;
  }
}
