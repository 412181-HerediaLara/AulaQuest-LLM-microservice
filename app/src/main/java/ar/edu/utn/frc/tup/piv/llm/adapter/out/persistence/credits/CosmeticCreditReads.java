package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CourseCreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Balance;
import ar.edu.utn.frc.tup.piv.llm.configuration.CreditBalanceSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CosmeticCreditFold;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/** Saldo cosmético calculado al leer: el único lugar con su lógica de
 * lectura. Devuelve los mismos modelos que el ledger, con reservas, deuda y
 * faltante siempre en cero, para que servicios, mappers y DTOs no cambien. */
@Component
public class CosmeticCreditReads {
  /** Orden del historial: más reciente primero, desempate estable por id. */
  static final Comparator<CreditReadModel.Movement> NEWEST_FIRST = Comparator
      .comparing(CreditReadModel.Movement::at).thenComparing(CreditReadModel.Movement::id).reversed();
  /** Estado de inicialización publicado: el saldo cosmético no se inicializa. */
  private static final String READY = "READY";
  /** Calidad de un movimiento leído de hechos ya registrados. */
  private static final String RECORDED = "RECORDED";
  /** Origen de un uso cosmético en el historial. */
  private static final String USAGE_SOURCE = "COSMETIC_USAGE";
  /** Orígenes que el contrato informa como recargas. */
  private static final Set<String> TOP_UPS = Set.of("ADMIN_TOP_UP", "PROFESSOR_TOP_UP");
  /** Base propia del servicio; nula si el modo cosmético está apagado. */
  private final NamedParameterJdbcTemplate jdbc;
  /** Modo de saldo y fecha de corte. */
  private final CreditBalanceSettings settings;

  /** @param jdbcParam base propia
   * @param settingsParam modo de saldo y fecha de corte */
  public CosmeticCreditReads(NamedParameterJdbcTemplate jdbcParam, CreditBalanceSettings settingsParam) {
    jdbc = jdbcParam;
    settings = settingsParam;
  }

  /** @return lecturas apagadas, para los adaptadores construidos sin Spring */
  static CosmeticCreditReads disabled() {
    return new CosmeticCreditReads(null, new CreditBalanceSettings(CreditBalanceSettings.BalanceMode.LEDGER));
  }

  /** @return si el saldo se calcula en modo cosmético */
  boolean active() {
    return settings.cosmetic();
  }

  /** @param account cohorte y alumno
   * @return saldo del alumno, vacío si no tiene entradas ni usos */
  CosmeticCreditFold.Result account(CreditReadModel.Account account) {
    var params = new MapSqlParameterSource("course", account.course()).addValue("student", account.student());
    return folds(CosmeticCreditSql.STUDENT, params).getOrDefault(new Key(account.course(), account.student()), empty());
  }

  /** @param course cohorte
   * @return saldo de cada alumno de la cohorte con entradas o usos */
  Map<Key, CosmeticCreditFold.Result> course(UUID course) {
    return folds(CosmeticCreditSql.COURSE, new MapSqlParameterSource("course", course));
  }

  /** @param course cohorte
   * @param students alumnos de la página
   * @return saldos cosméticos de los alumnos seleccionados */
  Map<Key, CosmeticCreditFold.Result> students(UUID course, List<UUID> students) {
    return folds(CosmeticCreditSql.STUDENTS, new MapSqlParameterSource("course", course).addValue("students", students));
  }

  /** @param organization organización del llamador
   * @return saldo de cada cuenta de todas sus cohortes */
  Map<Key, CosmeticCreditFold.Result> organization(UUID organization) {
    return folds(CosmeticCreditSql.ORGANIZATION, new MapSqlParameterSource("organization", organization));
  }

  /** Mismo Balance que el ledger: allocated = recibido, settled = usado; así
   * debt = max(usado − recibido, 0) y faltante = max(−disponible, 0) dan 0.
   * @param result saldo cosmético
   * @return finanzas en el modelo de lectura existente */
  static CreditReadModel.Finance finance(CosmeticCreditFold.Result result) {
    var balance = new Balance(result.receivedUsd(), BigDecimal.ZERO, result.usedUsd(), BigDecimal.ZERO, true);
    return new CreditReadModel.Finance(balance, READY, evidence(topUps(result)));
  }

  /** @param result saldo cosmético
   * @return lo usado por dominio, en orden estable */
  static List<CreditReadModel.CategoryUsage> categories(CosmeticCreditFold.Result result) {
    return result.usedByDomain().entrySet().stream().sorted(Map.Entry.comparingByKey())
        .map(entry -> new CreditReadModel.CategoryUsage(entry.getKey(), entry.getValue())).toList();
  }

  /** @param result saldo cosmético
   * @return movimientos visibles, el más reciente primero */
  static List<CreditReadModel.Movement> movements(CosmeticCreditFold.Result result) {
    var rows = new ArrayList<CreditReadModel.Movement>(result.movements().size());
    for (var step : result.movements()) {
      rows.add(step.isInflow() ? inflow(step) : usage(step));
    }
    rows.sort(NEWEST_FIRST);
    return List.copyOf(rows);
  }

  /** Suma alumno por alumno, sin compensar: deuda y faltante quedan en 0.
   * @param results saldos de las cuentas incluidas
   * @return totales de cohorte o plataforma */
  static CourseCreditReadModel.FinancialTotals totals(Collection<CosmeticCreditFold.Result> results) {
    BigDecimal received = BigDecimal.ZERO;
    BigDecimal used = BigDecimal.ZERO;
    BigDecimal topUps = BigDecimal.ZERO;
    for (var result : results) {
      received = received.add(result.receivedUsd());
      used = used.add(result.usedUsd());
      topUps = topUps.add(topUps(result));
    }
    var balance = new Balance(received, BigDecimal.ZERO, used, BigDecimal.ZERO, true);
    return new CourseCreditReadModel.FinancialTotals(new CreditReadModel.Finance(balance, "AGGREGATED", evidence(topUps)),
        BigDecimal.ZERO, BigDecimal.ZERO, results.size());
  }

  private Map<Key, CosmeticCreditFold.Result> folds(String scope, MapSqlParameterSource params) {
    params.addValue("since", Timestamp.from(settings.usageSince()));
    var inflows = new LinkedHashMap<Key, List<CosmeticCreditFold.Inflow>>();
    var usages = new LinkedHashMap<Key, List<CosmeticCreditFold.Usage>>();
    jdbc.query(CosmeticCreditSql.inflows(scope), params, rs -> {
      var key = new Key(rs.getObject("course_cohort_id", UUID.class), rs.getObject("student_id", UUID.class));
      inflows.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new CosmeticCreditFold.Inflow(
          "allocation:" + rs.getObject("id", UUID.class), rs.getTimestamp("at").toInstant(), rs.getBigDecimal("delta"),
          rs.getString("source"), rs.getObject("actor", UUID.class)));
    });
    jdbc.query(CosmeticCreditSql.usages(scope), params, rs -> {
      var key = new Key(rs.getObject("course_cohort_id", UUID.class), rs.getObject("student_id", UUID.class));
      UUID call = rs.getObject("first_call", UUID.class);
      usages.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new CosmeticCreditFold.Usage("usage:" + call,
          rs.getTimestamp("at").toInstant(), rs.getBigDecimal("cost"), rs.getString("domain"), call));
    });
    var keys = new LinkedHashMap<Key, Boolean>();
    inflows.keySet().forEach(key -> keys.put(key, true));
    usages.keySet().forEach(key -> keys.put(key, true));
    var results = new LinkedHashMap<Key, CosmeticCreditFold.Result>();
    keys.keySet().forEach(key -> results.put(key, CosmeticCreditFold.fold(inflows.getOrDefault(key, List.of()),
        usages.getOrDefault(key, List.of()))));
    return results;
  }

  /** @return saldo vacío para una cuenta sin movimientos */
  static CosmeticCreditFold.Result empty() {
    return CosmeticCreditFold.fold(List.of(), List.of());
  }

  private static BigDecimal topUps(CosmeticCreditFold.Result result) {
    return result.movements().stream().filter(step -> step.isInflow() && TOP_UPS.contains(step.inflow().source()))
        .map(CosmeticCreditFold.Step::appliedUsd).reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  private static CreditReadModel.FinancialEvidence evidence(BigDecimal topUps) {
    return new CreditReadModel.FinancialEvidence(topUps, BigDecimal.ZERO, false, false, 0);
  }

  private static CreditReadModel.Movement inflow(CosmeticCreditFold.Step step) {
    var inflow = step.inflow();
    String kind = switch (inflow.source()) {
      case "AUTO_INITIAL" -> "INITIAL_ALLOCATION";
      case "ADMIN_TOP_UP", "PROFESSOR_TOP_UP" -> "TOP_UP";
      default -> "ALLOCATION";
    };
    return new CreditReadModel.Movement(inflow.id(), step.at(), kind,
        new CreditReadModel.Posting(step.appliedUsd(), null, null, null, null),
        new CreditReadModel.MovementEvidence(RECORDED, false,
            new CreditReadModel.Origin(null, null, inflow.source(), inflow.actor(), null, null)), null);
  }

  private static CreditReadModel.Movement usage(CosmeticCreditFold.Step step) {
    var usage = step.usage();
    String kind = "agent".equals(usage.domain()) ? "NOTEBOOK_CONSUMPTION" : "CONSUMPTION";
    return new CreditReadModel.Movement(usage.id(), step.at(), kind,
        new CreditReadModel.Posting(step.appliedUsd(), null, null, null, null),
        new CreditReadModel.MovementEvidence(RECORDED, false,
            new CreditReadModel.Origin(usage.relatedCall(), null, USAGE_SOURCE, null, null, null)), usage.domain());
  }

  /** @param course cohorte
   * @param student alumno */
  record Key(UUID course, UUID student) { }
}
