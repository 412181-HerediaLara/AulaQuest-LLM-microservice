package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import java.math.BigDecimal;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Ledger del tope de respaldo en {@code llm.course_fallback_spend}. La reserva
 * es un solo {@code UPDATE ... WHERE spent + reserved + monto <= tope}: dos
 * llamadas simultáneas no pueden pasar del tope. Nunca borra filas.
 */
@Repository
public class FallbackSpendRepository implements FallbackSpendPort {
  /** Fila del período; el insert no pisa una existente. */
  private static final String ENSURE_ROW = "insert into llm.course_fallback_spend(organization_id,course_cohort_id,"
      + "function,period_key,cap_usd) values(?,?,?,?,?) on conflict do nothing";
  /** Clave de la fila. */
  private static final String BY_KEY = " where organization_id=? and course_cohort_id=? and function=? "
      + "and period_key=?";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio */
  public FallbackSpendRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public BigDecimal available(Key key, BigDecimal cap) {
    var spent = jdbc.query("select spent_usd + reserved_usd from llm.course_fallback_spend" + BY_KEY,
        (rs, row) -> rs.getBigDecimal(1), keyArgs(key)).stream().findFirst().orElse(BigDecimal.ZERO);
    return cap.subtract(spent).max(BigDecimal.ZERO);
  }

  /** {@inheritDoc} */
  @Override
  public boolean reserve(Key key, BigDecimal cap, BigDecimal amount) {
    jdbc.update(ENSURE_ROW, key.organizationId(), key.courseCohortId(), function(key), key.periodKey(), cap);
    return jdbc.update("update llm.course_fallback_spend set reserved_usd = reserved_usd + ?, cap_usd = ?, "
        + "updated_at = now()" + BY_KEY + " and spent_usd + reserved_usd + ? <= ?", amount, cap, key.organizationId(),
        key.courseCohortId(), function(key), key.periodKey(), amount, cap) == 1;
  }

  /** {@inheritDoc} */
  @Override
  public void release(Key key, BigDecimal amount) {
    jdbc.update("update llm.course_fallback_spend set reserved_usd = greatest(reserved_usd - ?, 0), "
        + "updated_at = now()" + BY_KEY, amount, key.organizationId(), key.courseCohortId(), function(key),
        key.periodKey());
  }

  /** {@inheritDoc} */
  @Override
  public void settle(Key key, BigDecimal reserved, BigDecimal actual) {
    // El costo real puede pasar de lo reservado: se cobra igual y el tope
    // guardado sube hasta cubrirlo, para que valga el CHECK de la tabla.
    // Las reservas siguientes se miden contra el tope de la política.
    jdbc.update("update llm.course_fallback_spend set reserved_usd = greatest(reserved_usd - ?, 0), "
        + "spent_usd = spent_usd + ?, cap_usd = greatest(cap_usd, spent_usd + ? + greatest(reserved_usd - ?, 0)), "
        + "updated_at = now()" + BY_KEY, reserved, actual, actual, reserved, key.organizationId(),
        key.courseCohortId(), function(key), key.periodKey());
  }

  private static String function(Key key) {
    return key.function().name().toLowerCase(Locale.ROOT);
  }

  private static Object[] keyArgs(Key key) {
    return new Object[] {key.organizationId(), key.courseCohortId(), function(key), key.periodKey()};
  }
}
