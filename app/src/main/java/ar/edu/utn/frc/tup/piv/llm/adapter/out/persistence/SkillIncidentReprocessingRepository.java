package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Adaptador JDBC del reproceso durable de una evaluación afectada por un
 * incidente de skill (V58, D-132). Reutiliza el snapshot de perfil inmutable ya
 * enlazado a la obligación y nunca expone la transcripción cruda: sólo su hash. */
@Repository
public class SkillIncidentReprocessingRepository implements SkillIncidentReprocessingPort {
  /** Column name shared by reprocessing query row mappers. */
  private static final String STATUS_COLUMN = "status";

  /** Ancho de {@code failure_reason}; coincide con la columna de V58. */
  private static final int MAX_REASON_LENGTH = 64;

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización del pedido: el incidente, la skill y el intento son los de ella. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param organizationsParam organización del pedido */
  public SkillIncidentReprocessingRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc}
   * @param incidentId incidente de origen
   * @return estado y motivo ciego del incidente, si existe */
  @Override
  public Optional<IncidentSnapshot> findIncident(UUID incidentId) {
    return jdbc
        .query(
            "select status, reason_code from llm.evaluator_incidents where id = ? and organization_id = ?",
            (rs, row) -> new IncidentSnapshot(rs.getString(STATUS_COLUMN), rs.getString("reason_code")),
            incidentId, organizations.organizationFilter())
        .stream()
        .findFirst();
  }

  /** {@inheritDoc}
   * @param skillVersionId versión a consultar
   * @return estado de la versión, si existe */
  @Override
  public Optional<SkillVersionSnapshot> findSkillVersion(UUID skillVersionId) {
    return jdbc
        .query(
            "select v.state from llm.evaluator_skill_versions v"
                + " join llm.evaluator_skill_artifacts a on a.artifact_id = v.artifact_id"
                + " join llm.evaluator_skills s on s.skill_key = a.skill_key"
                + " where v.skill_version_id = ? and (s.organization_id = ? or s.organization_id is null)",
            (rs, row) -> new SkillVersionSnapshot(rs.getString("state")),
            skillVersionId, organizations.organizationFilter())
        .stream()
        .findFirst();
  }

  /** {@inheritDoc}
   * @param attemptId intento afectado
   * @return partición, snapshot enlazado y hash de la transcripción, si existe */
  @Override
  public Optional<AttemptSnapshot> findAttempt(UUID attemptId) {
    return jdbc
        .query(
            """
            select d.course_cohort_id,
                   d.evaluation_profile_snapshot_id,
                   d.state,
                   s.profile_content::text as profile_content,
                   encode(sha256(convert_to(coalesce(d.transcript::text, '[]'), 'UTF8')),
                          'hex') as transcript_hash
              from llm.deferred_evaluations d
              left join llm.evaluation_profile_snapshots s
                on s.id = d.evaluation_profile_snapshot_id
             where d.attempt_id = ? and d.organization_id = ?
            """,
            (rs, row) ->
                new AttemptSnapshot(
                    rs.getObject("course_cohort_id", UUID.class),
                    rs.getObject("evaluation_profile_snapshot_id", UUID.class),
                    rs.getString("profile_content"),
                    rs.getString("transcript_hash"),
                    rs.getString("state")),
            attemptId, organizations.organizationFilter())
        .stream()
        .findFirst();
  }

  /** {@inheritDoc}
   * @param run datos de la subcorrida a registrar
   * @return la subcorrida insertada, o vacío si la clave ya existía */
  @Override
  @Transactional
  public Optional<ReprocessingRun> insertPending(PendingReprocessingRun run) {
    return jdbc
        .query(
            """
            insert into llm.skill_incident_reprocessing_runs
              (origin_incident_id, origin_skill_version_id, target_skill_version_id,
               target_attempt_id, course_cohort_id, idempotency_key, profile_snapshot_id,
               snapshot_content, request_id, traceparent)
            values (?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?)
            on conflict (idempotency_key) do nothing
            returning reprocessing_run_id, status
            """,
            (rs, row) ->
                new ReprocessingRun(
                    rs.getObject("reprocessing_run_id", UUID.class), rs.getString(STATUS_COLUMN)),
            run.originIncidentId(),
            run.originSkillVersionId(),
            run.targetSkillVersionId(),
            run.targetAttemptId(),
            run.courseCohortId(),
            run.idempotencyKey(),
            run.profileSnapshotId(),
            run.snapshotContent(),
            run.requestId(),
            run.traceparent())
        .stream()
        .findFirst();
  }

  /** {@inheritDoc}
   * @param idempotencyKey clave determinista del reproceso
   * @return la subcorrida registrada, si existe */
  @Override
  public Optional<ReprocessingRun> findByIdempotencyKey(String idempotencyKey) {
    return jdbc
        .query(
            """
            select reprocessing_run_id, status
              from llm.skill_incident_reprocessing_runs
             where idempotency_key = ?
            """,
            (rs, row) ->
                new ReprocessingRun(
                    rs.getObject("reprocessing_run_id", UUID.class), rs.getString(STATUS_COLUMN)),
            idempotencyKey)
        .stream()
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public void lockIncident(UUID incidentId) {
    jdbc.queryForList(
        "select pg_advisory_xact_lock(hashtextextended(cast(? as text), 0))",
        incidentId);
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasOpenRun(UUID incidentId) {
    Boolean found = jdbc.queryForObject(
        "select exists (select 1 from llm.skill_incident_reprocessing_runs"
            + " where origin_incident_id = ? and status in ('PENDING', 'RUNNING'))",
        Boolean.class,
        incidentId);
    return Boolean.TRUE.equals(found);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public Optional<ReprocessingRun> retryFailed(String idempotencyKey) {
    return jdbc.query(
        """
        update llm.skill_incident_reprocessing_runs
           set status = 'PENDING', failure_reason = null, started_at = null, completed_at = null
         where idempotency_key = ? and status = 'FAILED'
        returning reprocessing_run_id, status
        """,
        (rs, row) -> new ReprocessingRun(
            rs.getObject("reprocessing_run_id", UUID.class), rs.getString(STATUS_COLUMN)),
        idempotencyKey).stream().findFirst();
  }

  /** {@inheritDoc}
   * @param reprocessingRunId subcorrida a marcar */
  @Override
  @Transactional
  public void markRunning(UUID reprocessingRunId) {
    jdbc.update(
        """
        update llm.skill_incident_reprocessing_runs
           set status = 'RUNNING', started_at = now()
         where reprocessing_run_id = ? and status = 'PENDING'
        """,
        reprocessingRunId);
  }

  /** {@inheritDoc}
   * @param reprocessingRunId subcorrida a pausar */
  @Override
  @Transactional
  public void markAwaitingOriginResend(UUID reprocessingRunId) {
    jdbc.update(
        "update llm.skill_incident_reprocessing_runs"
            + " set status = 'AWAITING_ORIGIN_RESEND'"
            + " where reprocessing_run_id = ? and status = 'RUNNING'",
        reprocessingRunId);
  }

  /** {@inheritDoc}
   * @param reprocessingRunId subcorrida a cerrar */
  @Override
  @Transactional
  public void markCompleted(UUID reprocessingRunId) {
    jdbc.update(
        """
        update llm.skill_incident_reprocessing_runs
           set status = 'COMPLETED', completed_at = now()
         where reprocessing_run_id = ? and status = 'RUNNING'
        """,
        reprocessingRunId);
  }

  /** {@inheritDoc}
   * @param reprocessingRunId subcorrida a marcar
   * @param failureReason motivo ciego del fallo */
  @Override
  @Transactional
  public void markFailed(UUID reprocessingRunId, String failureReason) {
    jdbc.update(
        """
        update llm.skill_incident_reprocessing_runs
           set status = 'FAILED', failure_reason = ?, completed_at = now()
         where reprocessing_run_id = ? and status in ('PENDING', 'RUNNING')
        """,
        boundedReason(failureReason),
        reprocessingRunId);
  }

  /** {@inheritDoc}
   * @param request datos del reintento de reencolado
   * @return {@code true} si se actualizó exactamente una fila */
  @Override
  @Transactional
  public boolean reenqueueAttempt(ReenqueueRequest request) {
    UUID attemptId = request.attemptId();
    UUID originIncidentId = request.originIncidentId();
    String reason = request.reason();
    String idempotencyKey = request.idempotencyKey();
    String requestId = request.requestId();
    String traceparent = request.traceparent();
    return jdbc.update(
        """
        with resumed as (
        update llm.deferred_evaluations
           set state = 'QUEUED',
               resume_epoch = resume_epoch + 1,
               origin_incident_id = ?,
               next_attempt_at = now(),
               next_retry_at = now(),
               lease_id = null,
               lease_until = null,
               updated_at = now()
         where attempt_id = ?
           and state in ('DEFERRED', 'QUEUED', 'RETRY_WAIT')
           and transcript is not null
        returning attempt_id, resume_epoch - 1 as previous_epoch, resume_epoch as new_epoch
        )
        insert into llm.deferred_evaluation_resumptions
          (attempt_id, previous_epoch, new_epoch, admin_user_id, reason,
           idempotency_key, request_id, traceparent)
        select attempt_id, previous_epoch, new_epoch, null, ?, ?, ?, ?
          from resumed
        """,
        originIncidentId,
        attemptId,
        reason == null || reason.isBlank() ? "SKILL_INCIDENT_REPROCESSING" : reason,
        idempotencyKey,
        requestId == null || requestId.isBlank() ? idempotencyKey : requestId,
        traceparent) == 1;
  }

  /** Acota el motivo al ancho de la columna; nunca nulo.
   * @param reason motivo propuesto
   * @return motivo acotado y no vacío */
  private String boundedReason(String reason) {
    String value = reason == null || reason.isBlank() ? "REPROCESSING_FAILED" : reason.trim();
    return value.length() > MAX_REASON_LENGTH ? value.substring(0, MAX_REASON_LENGTH) : value;
  }
}
