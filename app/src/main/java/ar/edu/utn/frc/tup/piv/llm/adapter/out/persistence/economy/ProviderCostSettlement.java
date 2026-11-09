package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Delta append-only de evidencia, en la misma transacción que ai_call_log. */
final class ProviderCostSettlement {
  /** Unidad monetaria del catálogo existente. */
  private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
  /** JDBC de la transacción del hecho físico. */
  private final JdbcTemplate jdbc;
  /** Auditoría canónica. */
  private final EconomicSql sql;

  ProviderCostSettlement(JdbcTemplate jdbcParam, EconomicSql sqlParam) {
    jdbc = jdbcParam;
    sql = sqlParam;
  }

  // El balance del intento se bloquea antes de leer si la operación fue resuelta: la resolución
  // administrativa toma el mismo lock, así que la evidencia y la resolución se serializan y una
  // evidencia tardía nunca vuelve a debitar ni a retener sobre una operación ya liberada.
  void settle(UUID attemptId) {
    var states = jdbc.query("""
        select l.*, b.reserved_usd, r.account_id, r.closed_at, x.id is not null as resolved
        from llm.gateway_economic_attempt_balances b join llm.ai_call_log l on l.id = b.attempt_id
        join llm.gateway_economic_requests r on r.id = b.request_id
        left join llm.gateway_economic_exposure_resolutions x on x.operation_id = l.economic_operation_id
        where b.attempt_id = ? for update of b
        """, (rs, row) -> new Evidence(rs.getObject("economic_operation_id", UUID.class), rs.getObject("account_id", UUID.class),
        new Usage(rs.getObject("input_tokens", Integer.class), rs.getObject("output_tokens", Integer.class), rs.getString("usage_quality")),
        new AppliedPrice(rs.getBigDecimal("price_input_per_1k"), rs.getBigDecimal("price_output_per_1k"), rs.getString("price_source")),
        new Holding(rs.getBigDecimal("reserved_usd"), rs.getTimestamp("closed_at") != null, rs.getBoolean("resolved"))),
        attemptId);
    if (states.isEmpty()) {
      return;
    }
    Evidence state = states.getFirst();
    // La evidencia tardía queda en ai_call_log como hecho físico, pero la institución ya asumió ese
    // costo: el alumno no recibe un débito posterior a la resolución administrativa.
    if (state.inputPrice() == null || state.outputPrice() == null || state.input() == null && state.output() == null
        || state.resolved()) {
      return;
    }
    BigDecimal target = component(state.input(), state.inputPrice()).add(component(state.output(), state.outputPrice()))
        .divide(THOUSAND, EconomicMoney.SCALE, RoundingMode.HALF_UP);
    BigDecimal previous = jdbc.queryForObject("select coalesce(sum(delta_usd), 0) from llm.gateway_economic_entries"
        + " where attempt_id = ?", BigDecimal.class, attemptId);
    String quality = !state.complete() ? "PARTIAL" : "REPORTED".equals(state.usageQuality()) ? "CALCULATED" : "ESTIMATED";
    String reference = digest(state.input() + "|" + state.output() + "|" + state.usageQuality() + "|" + state.priceSource());
    int inserted = jdbc.update("""
        insert into llm.gateway_economic_entries(account_id, attempt_id, evidence_reference, delta_usd, cost_quality)
        values (?, ?, ?, ?, ?) on conflict (attempt_id, evidence_reference) do nothing
        """, state.account(), attemptId, reference, target.subtract(previous), quality);
    if (inserted > 0) {
      jdbc.update("update llm.gateway_economic_attempt_balances set held_usd = ? where attempt_id = ?",
          state.complete() ? BigDecimal.ZERO : state.reserved().subtract(target).max(BigDecimal.ZERO), attemptId);
      sql.event(state.operation(), "PROVIDER_COST_SETTLED", 1, reference);
    }
    if (state.closed()) {
      closeIfSettled(state.operation());
    }
  }

  void closeIfSettled(UUID operation) {
    Integer pending = jdbc.queryForObject("""
        select count(*) from llm.gateway_economic_attempt_balances b
        join llm.ai_call_log l on l.id = b.attempt_id
        where l.economic_operation_id = ? and (b.held_usd > 0 or l.input_tokens is null or l.output_tokens is null
          or not exists (select 1 from llm.gateway_economic_entries e where e.attempt_id = b.attempt_id))
        """, Integer.class, operation);
    if (pending != null && pending == 0) {
      int updated = jdbc.update("update llm.gateway_economic_operations set state = 'CONFIRMED',"
          + " resolution_reference = 'provider-cost-evidence', updated_at = clock_timestamp()"
          + " where id = ? and state = 'EXPOSED' and settlement_mode = 'PROVIDER_COST'", operation);
      if (updated > 0) {
        sql.event(operation, "CONFIRMED", 1, "provider-cost-evidence");
      }
    }
  }

  private static BigDecimal component(Integer tokens, BigDecimal price) {
    return tokens == null ? BigDecimal.ZERO : price.multiply(BigDecimal.valueOf(tokens));
  }

  private static String digest(String value) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 requerido por Java", impossible);
    }
  }

  /** @param operation operación hija
   * @param account pagador
   * @param usage uso sustentado o parcial
   * @param price snapshot original
   * @param holding cota retenida, cierre de la solicitud y resolución administrativa */
  private record Evidence(UUID operation, UUID account, Usage usage, AppliedPrice price, Holding holding) {
    BigDecimal reserved() {
      return holding.reserved();
    }
    boolean closed() {
      return holding.closed();
    }
    boolean resolved() {
      return holding.resolved();
    }
    Integer input() {
      return usage.input();
    }
    Integer output() {
      return usage.output();
    }
    String usageQuality() {
      return usage.quality();
    }
    BigDecimal inputPrice() {
      return price.input();
    }
    BigDecimal outputPrice() {
      return price.output();
    }
    String priceSource() {
      return price.source();
    }
    boolean complete() {
      return input() != null && output() != null;
    }
  }

  /** @param reserved cota retenida
   * @param closed solicitud cerrada
   * @param resolved operación resuelta como pérdida institucional */
  private record Holding(BigDecimal reserved, boolean closed, boolean resolved) { }

  /** @param input entrada conocida
   * @param output salida conocida
   * @param quality calidad de evidencia */
  private record Usage(Integer input, Integer output, String quality) { }

  /** @param input precio por millar de entrada
   * @param output precio por millar de salida
   * @param source revisión de tarifa */
  private record AppliedPrice(BigDecimal input, BigDecimal output, String source) { }
}
