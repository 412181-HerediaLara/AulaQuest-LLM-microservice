package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.inference;

import ar.edu.utn.frc.tup.piv.llm.application.inference.PracticalInferenceEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceStatusAnnouncer;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceCorrelation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceTimeline;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC de {@code inference_operations}. Cada transición es un compare-and-set
 * por estado; el worker toma filas con {@code FOR UPDATE SKIP LOCKED}. El
 * pedido se borra al terminar y la salida al vencer su retención.
 */
@Repository
@PracticalInferenceEnabled
public class JdbcInferenceOperationRepository implements InferenceOperationRepository {
  /** Logger; nunca recibe pedidos ni salidas. */
  private static final Logger LOG = LoggerFactory.getLogger(JdbcInferenceOperationRepository.class);
  /** Tabla de operaciones. */
  private static final String TABLE = "llm.inference_operations";
  /** Condición por identidad. */
  private static final String BY_KEY = " where caller_service = ? and course_cohort_id = ? and inference_id = ?";
  /** Columnas de la identidad que devuelven los claims. */
  private static final String KEY_COLUMNS = "caller_service, course_cohort_id, inference_id";
  /** Milisegundos por segundo, para pasar una duración a segundos. */
  private static final double MILLIS_PER_SECOND = 1000.0;
  /** Prefijo de las actualizaciones. */
  private static final String UPDATE = "update " + TABLE + " set ";
  /** Transición: escribe el estado completo si sigue en el leído. */
  private static final String TRANSITION_UPDATE = UPDATE + "status = ?, waiting_reason = ?, ai_hold_until = ?,"
      + " failure_reason = ?, failure_detail = ?, request_payload = ?::jsonb, output_raw_text = ?,"
      + " output_schema_valid = ?, output_schema_errors = ?::jsonb, finish_reason = ?, cost_state = ?,"
      + " cost_usd = ?, cost_measurement = ?, usage_input_tokens = ?, usage_output_tokens = ?,"
      + " usage_measurement = ?, model_provider = ?, model_id = ?, model_configuration_version = ?,"
      + " credential_scope = ?, fallback_reason = ?,"
      + " dispatched_at = case when ? then now() else dispatched_at end,"
      + " completed_at = case when ? then now() else null end,"
      + " output_expires_at = case when ? then now() + make_interval(secs => ?) else output_expires_at end,"
      + " lease_until = case when ? then now() + make_interval(secs => ?) when ? then null else lease_until end"
      + BY_KEY + " and status = ?";

  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;
  /** Traductor de filas. */
  private final InferenceOperationRows rows;
  /** Plazos de retención y de despacho. */
  private final InferenceRetention retention;
  /** Aviso de estado terminal al llamador; no hace nada con los eventos apagados. */
  private final InferenceStatusAnnouncer announcer;

  /** @param jdbcParam acceso JDBC a la base propia del servicio
   * @param mapper lector JSON
   * @param retentionParam plazos de retención y de despacho
   * @param announcerParam aviso de estado terminal */
  public JdbcInferenceOperationRepository(JdbcTemplate jdbcParam, ObjectMapper mapper,
      InferenceRetention retentionParam, InferenceStatusAnnouncer announcerParam) {
    this.jdbc = jdbcParam;
    this.rows = new InferenceOperationRows(mapper);
    this.retention = retentionParam;
    this.announcer = announcerParam;
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<InferenceOperation> find(InferenceKey key) {
    return jdbc.query("select * from " + TABLE + BY_KEY, (rs, n) -> rows.operation(rs), keyArgs(key))
        .stream().findFirst();
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<InferenceTimeline> timeline(InferenceKey key) {
    return jdbc.query("select created_at, dispatched_at, completed_at, output_purged_at from " + TABLE + BY_KEY,
        (rs, n) -> InferenceOperationRows.timeline(rs), keyArgs(key)).stream().findFirst();
  }

  /** {@inheritDoc}. */
  @Override
  public void markProviderWait(InferenceKey key) {
    jdbc.update(UPDATE + "provider_wait_started_at = coalesce(provider_wait_started_at, now())" + BY_KEY,
        keyArgs(key));
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<Instant> providerWaitStartedAt(InferenceKey key) {
    return jdbc.query("select provider_wait_started_at from " + TABLE + BY_KEY,
        (rs, n) -> Optional.ofNullable(rs.getTimestamp(1)).map(Timestamp::toInstant), keyArgs(key))
        .stream().findFirst().flatMap(started -> started);
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<InferenceCorrelation> correlation(InferenceKey key) {
    return jdbc.query("select request_id, traceparent from " + TABLE + BY_KEY,
        (rs, n) -> new InferenceCorrelation(rs.getString("request_id"), rs.getString("traceparent")),
        keyArgs(key)).stream().findFirst();
  }

  /** {@inheritDoc}. */
  @Override
  public boolean insert(InferenceOperation operation) {
    var key = operation.key();
    var payload = operation.payload();
    return jdbc.update("insert into " + TABLE + " (" + KEY_COLUMNS + ", request_sha256, purpose,"
            + " external_reference, status, waiting_reason, ai_hold_until, request_payload, estimated_usd,"
            + " request_id, traceparent, idempotency_expires_at) values (?, ?, ?, ?, 'PRACTICAL_GRADER', ?, ?, ?, ?,"
            + " ?::jsonb, ?, ?, ?, now() + make_interval(secs => ?)) on conflict do nothing",
        key.callerService(), key.courseCohortId(), key.inferenceId(), operation.requestHash(),
        payload.externalReference(), operation.status().name(), name(operation.detail().waitReason()),
        timestamp(operation.detail().aiHoldUntil()), rows.payloadJson(payload), payload.estimatedUsd(),
        MDC.get("requestId"), MDC.get("traceparent"), seconds(retention.idempotency())) == 1;
  }

  /** {@inheritDoc}. */
  @Override
  public boolean replace(InferenceOperation current, InferenceOperation next) {
    boolean replaced = transition(current, next);
    if (replaced && next.status().terminal()) {
      announce(current, next);
    }
    return replaced;
  }

  // El aviso va después de guardar y nunca deshace el estado: si no se pudo
  // encolar, el resultado queda igual y el llamador lo lee con el GET.
  private void announce(InferenceOperation current, InferenceOperation terminal) {
    try {
      announcer.announce(terminal, current.payload() == null ? null : current.payload().externalReference());
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo encolar el aviso de la inferencia {} ({}): {}", terminal.key().inferenceId(),
          terminal.status(), failure.getClass().getSimpleName());
    }
  }

  private boolean transition(InferenceOperation current, InferenceOperation next) {
    var detail = next.detail();
    var run = detail.run();
    var usage = run == null ? null : run.usage();
    var model = run == null ? null : run.model();
    boolean terminal = next.status().terminal();
    boolean dispatched = next.status() == InferenceStatus.DISPATCHED;
    var key = current.key();
    return jdbc.update(TRANSITION_UPDATE, next.status().name(), name(detail.waitReason()),
        timestamp(next.status() == InferenceStatus.WAITING ? detail.aiHoldUntil() : null),
        name(detail.failureReason()),
        detail.failureMessage(), rows.payloadJson(next.payload()), detail.output(),
        detail.output() == null ? null : next.status() == InferenceStatus.COMPLETED,
        rows.violationsJson(detail.violations()), run == null ? null : name(run.finish()), next.cost().state().name(),
        next.cost().estimatedUsd(), name(next.cost().measurement()),
        usage == null ? null : usage.inputTokens(), usage == null ? null : usage.outputTokens(), measurement(usage),
        model == null ? null : model.provider(), model == null ? null : model.modelId(),
        model == null ? null : model.configurationVersion(), credentialScope(run), fallbackReason(run),
        dispatched, terminal,
        terminal && detail.output() != null, seconds(retention.output()), dispatched,
        seconds(retention.dispatchLease()), terminal, key.callerService(), key.courseCohortId(),
        key.inferenceId(), current.status().name()) == 1;
  }

  /** {@inheritDoc}. */
  @Override
  public List<InferenceKey> claimRunnable(int limit, Duration backoff) {
    return claim("status in ('ACCEPTED', 'WAITING') and (lease_until is null or lease_until <= now())",
        limit, backoff);
  }

  /** {@inheritDoc}. */
  @Override
  public List<InferenceKey> claimUnresolved(int limit, Duration backoff) {
    return claim("(status = 'OUTCOME_UNKNOWN' and (lease_until is null or lease_until <= now()))"
        + " or (status = 'DISPATCHED' and lease_until <= now())", limit, backoff);
  }

  /** {@inheritDoc}. */
  @Override
  public List<InferenceKey> claimExpiredHolds(int limit, Duration backoff) {
    return claim("status = 'WAITING' and ai_hold_until <= now()", limit, backoff);
  }

  private List<InferenceKey> claim(String condition, int limit, Duration backoff) {
    return jdbc.query(UPDATE + "lease_until = now() + make_interval(secs => ?)"
            + " where (" + KEY_COLUMNS + ") in (select " + KEY_COLUMNS + " from " + TABLE + " where " + condition
            + " order by created_at for update skip locked limit ?) returning " + KEY_COLUMNS,
        (rs, n) -> new InferenceKey(rs.getString("caller_service"), rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("inference_id", UUID.class)),
        seconds(backoff), limit);
  }

  /** {@inheritDoc}. */
  @Override
  public void wake(InferenceKey key) {
    jdbc.update(UPDATE + "lease_until = null" + BY_KEY + " and status = 'WAITING'", keyArgs(key));
  }

  /** {@inheritDoc}. */
  @Override
  public int purge(Instant now) {
    var at = Timestamp.from(now);
    int purged = jdbc.update(UPDATE + "output_raw_text = null, output_schema_errors = null,"
        + " output_purged_at = ? where output_expires_at <= ? and output_purged_at is null"
        + " and output_raw_text is not null", at, at);
    // OUTCOME_UNKNOWN no tiene estado terminal propio: vencida la marca de
    // idempotencia se descarta junto con su reserva, para no acumular filas
    // que el proveedor nunca podrá reconciliar.
    jdbc.update("with gone as (delete from " + TABLE + " where idempotency_expires_at <= ?"
        + " and status in ('COMPLETED', 'FAILED', 'CANCELLED', 'OUTCOME_UNKNOWN') returning " + KEY_COLUMNS + ")"
        + " delete from llm.inference_budget_reservations r using gone g where r.caller_service = g.caller_service"
        + " and r.course_cohort_id = g.course_cohort_id and r.inference_id = g.inference_id", at);
    return purged;
  }

  private static Object[] keyArgs(InferenceKey key) {
    return new Object[] {key.callerService(), key.courseCohortId(), key.inferenceId()};
  }

  private static Timestamp timestamp(Instant value) {
    return value == null ? null : Timestamp.from(value);
  }

  private static String name(Enum<?> value) {
    return value == null ? null : value.name();
  }

  private static String credentialScope(ModelRun run) {
    return run == null || run.credential() == null ? null : run.credential().scope().name();
  }

  private static String fallbackReason(ModelRun run) {
    return run == null || run.credential() == null ? null : name(run.credential().fallbackReason());
  }

  private static String measurement(ModelRun.Usage usage) {
    if (usage == null) {
      return null;
    }
    return usage.providerReported() ? "PROVIDER_REPORTED" : "ESTIMATED";
  }

  private static double seconds(Duration duration) {
    return duration.toMillis() / MILLIS_PER_SECOND;
  }
}
