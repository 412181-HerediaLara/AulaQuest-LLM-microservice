package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CourseCreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CosmeticCreditFold;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;

/** Hidrata la página con consultas por lote sobre el mismo snapshot. */
final class CourseCreditRosterDetails {
  /** ID del alumno que agrupa las filas físicas y monetarias. */
  private static final String USER_ID = "user_id";
  /** IDs enviados a PostgreSQL como arreglos para la lectura financiera. */
  private static final String UUID_TYPE = "uuid";
  /** Saldo individual y evidencia para los alumnos elegidos por la página. */
  private static final String LEDGER_SQL = """
      select selected.student_id, b.*, t.*
      from unnest(cast(:student_keys as uuid[]), cast(:account_keys as uuid[])) selected(student_id, account_id)
      cross join lateral (
      """ + perStudent(CreditSummarySql.BALANCE) + """
      ) b cross join lateral (
      """ + perStudent(CreditSummarySql.TOTALS) + """
      ) t
      """;

  /** Conexión JDBC que participa en la transacción de la página. */
  private final NamedParameterJdbcTemplate jdbc;

  /** @param jdbcParam acceso a la base de LLM */
  CourseCreditRosterDetails(NamedParameterJdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
  }

  /** @param course cohorte
   * @param students alumnos de la página que tienen registro
   * @param params período, granularidad y cohorte
   * @param asOf instante de la consulta
   * @param folds saldos cosméticos, o null para leer el ledger
   * @return detalle por alumno */
  Map<UUID, CourseCreditReadModel.Student> read(UUID course, List<UUID> students,
      MapSqlParameterSource params, Instant asOf, Map<CosmeticCreditReads.Key, CosmeticCreditFold.Result> folds) {
    params.addValue("students", students);
    var activity = activity(params);
    var usage = usage(params);
    var ledger = folds == null ? ledger(course, students, params) : Map.<UUID, CreditReadModel.Finance>of();
    var details = new HashMap<UUID, CourseCreditReadModel.Student>();
    for (UUID id : students) {
      details.put(id, student(course, id, asOf, folds, ledger.get(id), activity.get(id),
          usage.getOrDefault(id, CourseCreditPhysicalRows.NO_USAGE)));
    }
    return details;
  }

  private static CourseCreditReadModel.Student student(UUID course, UUID id, Instant asOf,
      Map<CosmeticCreditReads.Key, CosmeticCreditFold.Result> folds, CreditReadModel.Finance finance,
      CourseCreditPhysicalRows physical, CreditReadModel.Usage assistance) {
    var account = CreditReadModel.studentAccount(course, id);
    CreditReadModel.Summary summary;
    if (folds == null) {
      summary = new CreditReadModel.Summary(account, asOf, finance, assistance);
    } else {
      var balance = folds.getOrDefault(new CosmeticCreditReads.Key(course, id), CosmeticCreditReads.empty());
      summary = new CreditReadModel.Summary(account, asOf, CosmeticCreditReads.finance(balance),
          assistance, CosmeticCreditReads.categories(balance));
    }
    return new CourseCreditReadModel.Student(summary,
        physical == null ? CourseCreditPhysicalRows.NO_ACTIVITY : physical.report());
  }

  private Map<UUID, CourseCreditPhysicalRows> activity(MapSqlParameterSource params) {
    var rows = new HashMap<UUID, CourseCreditPhysicalRows>();
    jdbc.query(CourseCreditSql.PHYSICAL_BY_STUDENT, params, rs -> {
      rows.computeIfAbsent(rs.getObject(USER_ID, UUID.class), id -> new CourseCreditPhysicalRows()).accept(rs);
    });
    return rows;
  }

  private Map<UUID, CreditReadModel.Usage> usage(MapSqlParameterSource params) {
    var result = new HashMap<UUID, CreditReadModel.Usage>();
    jdbc.query(CreditSummarySql.USAGE_BY_STUDENT, params, rs -> {
      result.put(rs.getObject(USER_ID, UUID.class), JdbcCreditQueryAdapter.readUsage(rs));
    });
    return result;
  }

  private Map<UUID, CreditReadModel.Finance> ledger(UUID course, List<UUID> students, MapSqlParameterSource params) {
    var ids = students.stream().map(id -> new EconomicAccount(EconomicAccount.Kind.STUDENT, course, id).id()).toArray();
    params.addValue("student_keys", new SqlArrayValue(UUID_TYPE, students.toArray()))
        .addValue("account_keys", new SqlArrayValue(UUID_TYPE, ids));
    var amounts = new HashMap<UUID, CreditReadModel.Finance>();
    jdbc.query(LEDGER_SQL, params, rs -> {
      var finance = new CreditReadModel.Finance(JdbcCreditQueryAdapter.readBalance(rs), rs.getString("initialization"),
          JdbcCreditQueryAdapter.readEvidence(rs));
      amounts.put(rs.getObject("student_id", UUID.class), finance);
    });
    return amounts;
  }

  private static String perStudent(String sql) {
    return sql.replace(":account", "selected.account_id").replace(":student", "selected.student_id");
  }
}
