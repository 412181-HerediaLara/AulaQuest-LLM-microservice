package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CourseCreditReadModel.RosterMember;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CosmeticCreditFold;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditRosterQuery;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;

/** Ordena y cuenta el padrón autorizado antes de leer sus detalles. */
final class CourseCreditRosterReader {
  /** Identificadores del padrón de Cursos y candidatos locales. */
  private static final String ROSTER = """
      with roster as (
        select * from unnest(cast(:ids as uuid[]), cast(:active as boolean[]),
          cast(:named as boolean[]), cast(:ranks as integer[])) r(id, active, named, rank)
      ), candidates as (
      """ + CourseCreditSql.CANDIDATES + """
      ), eligible as (
        select r.*, c.student_id is not null as has_record
        from roster r left join candidates c on c.student_id = r.id and r.active
        where r.named or c.student_id is not null
      )
      """;

  /** Finanzas en modo ledger, según el mismo saldo que el detalle. */
  private static final String BALANCE_JOIN = """
       left join llm.gateway_economic_accounts financial
         on financial.course_cohort_id=:course and financial.kind='STUDENT' and financial.student_id=e.id and e.has_record
       left join lateral (
      """ + CreditSummarySql.BALANCE.replace(":account", "financial.id").replace(":student", "e.id") + """
      ) b on e.has_record
      """;

  /** Mismo subtotal físico conocido que presenta la tabla de actividad. */
  private static final String COST_JOIN = """
      left join (
        select user_id, coalesce(sum(cost_usd),0) as cost
        from llm.ai_call_log where course_cohort_id=:course and occurred_at>=:from and occurred_at<:until
        group by user_id
      ) physical on physical.user_id=e.id and e.has_record
      """;

  /** Datos del repositorio local. */
  private final NamedParameterJdbcTemplate jdbc;
  /** Proyección contable en modo cosmético. */
  private final CosmeticCreditReads cosmetic;
  /** Saldos ya calculados si el orden cosmético necesitó leer toda la cohorte. */
  private Map<CosmeticCreditReads.Key, CosmeticCreditFold.Result> courseFolds;

  /** @param jdbcParam base local
   * @param cosmeticParam modo y lectura cosmética */
  CourseCreditRosterReader(NamedParameterJdbcTemplate jdbcParam, CosmeticCreditReads cosmeticParam) {
    jdbc = jdbcParam;
    cosmetic = cosmeticParam;
  }

  /** @param page filtros y orden
   * @param members prerrequisitos de matrícula, filtrados por nombre
   * @param params cohorte y período
   * @param course cohorte para el saldo cosmético
   * @return posiciones de esta página y total completo */
  Page page(CourseCreditRosterQuery page, List<RosterMember> members, MapSqlParameterSource params, UUID course) {
    if (members.isEmpty()) {
      return new Page(List.of(), 0);
    }
    params.addValue("ids", new SqlArrayValue("uuid", members.stream().map(RosterMember::id).toArray()))
        .addValue("active", new SqlArrayValue("boolean", members.stream().map(RosterMember::active).toArray()))
        .addValue("named", new SqlArrayValue("boolean", members.stream().map(RosterMember::named).toArray()))
        .addValue("ranks", new SqlArrayValue("integer", members.stream().map(RosterMember::rank).toArray()))
        .addValue("limit", page.size()).addValue("offset", page.offset());
    Order order = order(page.column(), params, course);
    String sort = " order by sort_value" + (page.descending() ? " desc" : " asc") + " nulls last, rank, id";
    return jdbc.query(ROSTER + ", selected as (select e.*, " + order.value() + " as sort_value from eligible e "
        + order.join() + sort + " limit :limit offset :offset) "
        + "select selected.*, totals.count from (select count(*) from eligible) totals left join selected on true"
        + sort, params, rs -> {
          var rows = new ArrayList<Position>();
          long count = 0;
          while (rs.next()) {
            count = rs.getLong("count");
            UUID id = rs.getObject("id", UUID.class);
            if (id != null) {
              rows.add(new Position(id, rs.getBoolean("has_record")));
            }
          }
          return new Page(List.copyOf(rows), count);
        });
  }

  private Order order(CourseCreditRosterQuery.Column column, MapSqlParameterSource params, UUID course) {
    return switch (column) {
      case NAME -> new Order("case when e.named then e.rank end", "");
      case COST -> new Order("case when e.has_record then coalesce(physical.cost,0) end", COST_JOIN);
      default -> cosmetic.active() ? cosmeticOrder(column, params, course) : ledgerOrder(column);
    };
  }

  private static Order ledgerOrder(CourseCreditRosterQuery.Column column) {
    String value = switch (column) {
      case ALLOCATED -> "b.allocated";
      case CONSUMED -> "b.historical+b.settled";
      case AVAILABLE -> "b.allocated-b.historical-b.settled-b.reserved";
      default -> throw new IllegalArgumentException("Criterio monetario inválido");
    };
    return new Order(value, BALANCE_JOIN);
  }

  private Order cosmeticOrder(CourseCreditRosterQuery.Column column, MapSqlParameterSource params, UUID course) {
    var ids = new ArrayList<UUID>();
    var values = new ArrayList<BigDecimal>();
    courseFolds = cosmetic.course(course);
    courseFolds.forEach((key, fold) -> {
      ids.add(key.student());
      BigDecimal value = switch (column) {
        case ALLOCATED -> fold.receivedUsd();
        case CONSUMED -> fold.usedUsd();
        case AVAILABLE -> fold.receivedUsd().subtract(fold.usedUsd());
        default -> throw new IllegalArgumentException("Criterio monetario inválido");
      };
      values.add(value);
    });
    params.addValue("credit_ids", new SqlArrayValue("uuid", ids.toArray()))
        .addValue("credit_values", new SqlArrayValue("numeric", values.toArray()));
    return new Order("case when e.has_record then coalesce(c.value,0) end", """
        left join unnest(cast(:credit_ids as uuid[]), cast(:credit_values as numeric[])) c(id, value)
          on c.id=e.id and e.has_record
        """);
  }

  /** @param course cohorte
   * @param students alumnos de la página
   * @return saldos ya calculados o consultados en un solo lote */
  Map<CosmeticCreditReads.Key, CosmeticCreditFold.Result> cosmeticFolds(UUID course, List<UUID> students) {
    return courseFolds == null ? cosmetic.students(course, students) : courseFolds;
  }

  /** @param value columna calculada para ordenar
   * @param join datos necesarios para calcularla */
  private record Order(String value, String join) { }

  /** @param id alumno ordenado
   * @param hasRecord tiene hechos para hidratar */
  record Position(UUID id, boolean hasRecord) { }

  /** @param items posiciones de la página
   * @param total cantidad antes del límite */
  record Page(List<Position> items, long total) { }
}
