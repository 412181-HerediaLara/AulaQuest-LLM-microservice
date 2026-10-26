package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationEvidencePort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ModelInvocationEvidence;
import java.sql.Timestamp;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC adapter that persists hash-only invocation evidence in V79. */
@Repository
public class ModelInvocationEvidenceRepository implements ModelInvocationEvidencePort {
  /** JDBC access to the service-owned database. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam service-owned database access */
  public ModelInvocationEvidenceRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public void save(ModelInvocationEvidence evidence) {
    jdbc.update(
        """
        insert into llm.model_invocation_evidence
          (invocation_id, course_id, evaluation_id, calibration_run_id,
           evaluation_profile_snapshot_id, profile_hash, schema_version, deployment_id,
           request_hash, response_hash, validation_status, failure_code, occurred_at,
           request_id, traceparent)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        evidence.identity().invocationId(), evidence.identity().courseId(),
        evidence.target().evaluationId(),
        evidence.target().calibrationRunId(), evidence.profile().snapshotId(),
        evidence.profile().hash(), evidence.profile().schemaVersion(),
        evidence.profile().deploymentId(), evidence.hashes().requestHash(),
        evidence.hashes().responseHash(), evidence.validation().status(),
        evidence.validation().failureCode(), Timestamp.from(evidence.trace().occurredAt()),
        evidence.trace().requestId(), evidence.trace().traceparent());
  }
}
