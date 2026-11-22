package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CourseCreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Reúne los totales y las dimensiones de una consulta de actividad física. */
final class CourseCreditPhysicalRows {
  /** Misma estadística que una agregación SQL sin llamadas. */
  static final CreditReadModel.Usage NO_USAGE = new CreditReadModel.Usage(
      new CreditReadModel.Tokens(0, 0L, 0L, 0, 0),
      new CreditReadModel.UsageFlags(false, false, 0, 0, 0));

  /** Informe vacío para alumnos con crédito y sin llamadas. */
  static final CourseCreditReadModel.PhysicalReport NO_ACTIVITY = new CourseCreditReadModel.PhysicalReport(
      new CourseCreditReadModel.PhysicalStats(NO_USAGE, BigDecimal.ZERO, BigDecimal.ZERO, 0, 0, 0), List.of(), List.of());

  /** Total de todas las llamadas. */
  private CourseCreditReadModel.PhysicalStats total = NO_ACTIVITY.totals();
  /** Desglose por dominio. */
  private final List<CourseCreditReadModel.Group> domains = new ArrayList<>();
  /** Desglose por período. */
  private final List<CourseCreditReadModel.Group> periods = new ArrayList<>();

  /** Crea un acumulador para una cohorte o un alumno. */
  CourseCreditPhysicalRows() {
    // Los acumuladores ya se inicializan al declarar los campos.
  }

  /** @param row fila agrupada por el SQL
   * @throws SQLException si JDBC no puede leer la fila */
  void accept(ResultSet row) throws SQLException {
    var stats = new CourseCreditReadModel.PhysicalStats(JdbcCreditQueryAdapter.readUsage(row), row.getBigDecimal("cost"),
        row.getBigDecimal("known_cost"), row.getLong("reported"), row.getLong("estimated_costs"), row.getLong("unknown_costs"));
    switch (row.getString("dimension")) {
      case "DOMAIN" -> domains.add(new CourseCreditReadModel.Group(row.getString("domain"), stats));
      case "PERIOD" -> periods.add(new CourseCreditReadModel.Group(row.getString("period_start"), stats));
      default -> {
        total = stats;
      }
    }
  }

  /** @return actividad física de la entidad */
  CourseCreditReadModel.PhysicalReport report() {
    return new CourseCreditReadModel.PhysicalReport(total, List.copyOf(domains), List.copyOf(periods));
  }
}
