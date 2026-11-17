package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.inference;

import ar.edu.utn.frc.tup.piv.llm.application.inference.PracticalInferenceEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Bolsa propia del evaluador de prácticos, separada de la del evaluador del
 * tutor: cada operación reserva su costo estimado y el curso no puede pasar su
 * tope en la ventana configurada. Lo reservado, lo liquidado y lo incierto
 * (reserva tomada) cuentan; lo liberado no.
 */
@Repository
@PracticalInferenceEnabled
public class JdbcInferenceBudget implements InferenceBudgetPort {
  /** Tabla de reservas. */
  private static final String TABLE = "llm.inference_budget_reservations";
  /** Condición por identidad. */
  private static final String BY_KEY = " where caller_service = ? and course_cohort_id = ? and inference_id = ?";
  /** Milisegundos por segundo, para pasar una duración a segundos. */
  private static final double MILLIS_PER_SECOND = 1000.0;

  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;
  /** Transacción del chequeo y la reserva, serializada por curso. */
  private final TransactionTemplate transactions;
  /** Tope por curso en la ventana. */
  private final BigDecimal courseCapUsd;
  /** Ventana en la que se suma el gasto del curso. */
  private final Duration window;

  /** @param jdbcParam acceso JDBC a la base propia del servicio
   * @param transactionsParam gestor de la transacción de la reserva
   * @param capParam tope en USD por curso en la ventana
   * @param windowParam ventana de suma del gasto */
  public JdbcInferenceBudget(JdbcTemplate jdbcParam, PlatformTransactionManager transactionsParam,
      @Value("${llm.inference.practical.budget.course-cap-usd:5}") BigDecimal capParam,
      @Value("${llm.inference.practical.budget.window:P30D}") Duration windowParam) {
    if (capParam.signum() < 0 || windowParam.isNegative() || windowParam.isZero()) {
      throw new IllegalArgumentException("practical budget cap and window must be positive");
    }
    this.jdbc = jdbcParam;
    this.transactions = new TransactionTemplate(transactionsParam);
    this.courseCapUsd = capParam;
    this.window = windowParam;
  }

  /** {@inheritDoc}. */
  @Override
  public boolean reserve(InferenceKey key, BigDecimal estimatedUsd) {
    return Boolean.TRUE.equals(transactions.execute(status -> reserveLocked(key, estimatedUsd)));
  }

  private boolean reserveLocked(InferenceKey key, BigDecimal estimatedUsd) {
    RowCallbackHandler ignore = rs -> { };
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", ignore,
        "inference-budget:" + key.courseCohortId());
    var held = jdbc.queryForList("select state from " + TABLE + BY_KEY, String.class,
        key.callerService(), key.courseCohortId(), key.inferenceId());
    if (!held.isEmpty() && !"RELEASED".equals(held.getFirst())) {
      return true;
    }
    var rule = ruleOf(key.courseCohortId());
    var spent = jdbc.queryForObject("select coalesce(sum(case when state = 'SETTLED' then settled_usd"
            + " else reserved_usd end), 0) from " + TABLE + " where course_cohort_id = ? and state <> 'RELEASED'"
            + " and created_at > now() - make_interval(secs => ?)",
        BigDecimal.class, key.courseCohortId(), rule.window().toMillis() / MILLIS_PER_SECOND);
    if (spent.add(estimatedUsd).compareTo(rule.capUsd()) > 0) {
      return false;
    }
    jdbc.update("insert into " + TABLE + " (caller_service, course_cohort_id, inference_id, reserved_usd)"
            + " values (?, ?, ?, ?) on conflict (caller_service, course_cohort_id, inference_id) do update"
            + " set state = 'RESERVED', reserved_usd = excluded.reserved_usd, settled_usd = null,"
            + " created_at = now(), updated_at = now()",
        key.callerService(), key.courseCohortId(), key.inferenceId(), estimatedUsd);
    return true;
  }

  // An admin can set the cap and the window of one course; without a row
  // the defaults rule. The row is read within the organization that owns the
  // course: an override stored under another organization is not this course's.
  private Rule ruleOf(UUID course) {
    return jdbc.query("select cap_usd, window_days from llm.course_practical_grader_budget"
        + " where course_cohort_id = ? and organization_id ="
        + " (select o.organization_id from llm.course_organizations o where o.course_id = ?)",
        (rs, row) -> new Rule(rs.getBigDecimal("cap_usd"), Duration.ofDays(rs.getInt("window_days"))), course,
        course)
        .stream().findFirst().orElseGet(() -> new Rule(courseCapUsd, window));
  }

  /** @param capUsd cap of the course in the window
   * @param window span the spend of the course is summed over */
  private record Rule(BigDecimal capUsd, Duration window) { }

  /** {@inheritDoc}. */
  @Override
  public void release(InferenceKey key) {
    jdbc.update("update " + TABLE + " set state = 'RELEASED', updated_at = now()" + BY_KEY
        + " and state = 'RESERVED'", key.callerService(), key.courseCohortId(), key.inferenceId());
  }

  /** {@inheritDoc}. */
  @Override
  public void record(InferenceKey key, BigDecimal actualUsd) {
    // Without the cap check and without the course lock: the spend already
    // happened, so it only has to be counted. Replaying it keeps one row.
    jdbc.update("insert into " + TABLE + " (caller_service, course_cohort_id, inference_id, state, reserved_usd,"
            + " settled_usd) values (?, ?, ?, 'SETTLED', ?, ?) on conflict (caller_service, course_cohort_id,"
            + " inference_id) do update set state = 'SETTLED', settled_usd = excluded.settled_usd,"
            + " updated_at = now()",
        key.callerService(), key.courseCohortId(), key.inferenceId(), actualUsd, actualUsd);
  }

  /** {@inheritDoc}. */
  @Override
  public void settle(InferenceKey key, BigDecimal actualUsd) {
    jdbc.update("update " + TABLE + " set state = 'SETTLED', settled_usd = ?, updated_at = now()" + BY_KEY
        + " and state = 'RESERVED'", actualUsd, key.callerService(), key.courseCohortId(), key.inferenceId());
  }
}
