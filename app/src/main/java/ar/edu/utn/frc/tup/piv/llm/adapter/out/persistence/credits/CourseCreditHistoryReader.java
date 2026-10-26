package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CourseCreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditQuery;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** Historia de cuentas de alumnos, no un gasto reconstruido desde llamadas. */
final class CourseCreditHistoryReader {
  /** Capacidad inicial para la unión de fuentes históricas. */
  private static final int QUERY_CAPACITY = 8192;
  /** Participa en el snapshot del adaptador de cohorte. */
  private final NamedParameterJdbcTemplate jdbc;

  CourseCreditHistoryReader(NamedParameterJdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
  }

  CourseCreditReadModel.History history(CourseCreditQuery query, Instant observed) {
    String binding = CreditPageCursor.binding("cohort-history|" + query.course() + "|" + query.student()
        + "|" + query.view() + "|" + query.period());
    var position = CreditPageCursor.decode(query.cursor(), binding, observed);
    var params = new MapSqlParameterSource("course", query.course()).addValue("student", query.student())
        .addValue("watermark", Timestamp.from(position.watermark()));
    var source = new StringBuilder(QUERY_CAPACITY).append(source(query));
    if (query.period() != null) {
      params.addValue("from", Timestamp.from(query.period().fromInstant()))
          .addValue("until", Timestamp.from(query.period().toExclusiveInstant()));
      source.append(" and h.at>=:from and h.at<:until");
    }
    if (position.id() != null) {
      params.addValue("after_at", Timestamp.from(position.at())).addValue("after_id", position.id());
      Integer found = jdbc.queryForObject("select count(*) from (" + source
          + ") previous where row_id=:after_id and at=:after_at", params, Integer.class);
      if (found == null || found != 1) {
        throw CreditPageCursor.invalid();
      }
      source.append(" and (h.at<:after_at or (h.at=:after_at and h.row_id<:after_id))");
    }
    params.addValue("limit", query.limit() + 1);
    var rows = jdbc.query(source + " order by h.at desc,h.row_id desc limit :limit", params,
        (rs, row) -> new CourseCreditReadModel.Movement(rs.getObject("student_id", UUID.class),
            rs.getString("attributed_domain"), JdbcCreditQueryAdapter.movement(rs)));
    boolean more = rows.size() > query.limit();
    var page = more ? List.copyOf(rows.subList(0, query.limit())) : List.copyOf(rows);
    String next = more ? CreditPageCursor.encode(binding, new CreditPageCursor.Position(position.watermark(),
        page.getLast().movement().at(), page.getLast().movement().id())) : null;
    return new CourseCreditReadModel.History(observed, page, next);
  }

  private static String source(CourseCreditQuery query) {
    String rows = CreditHistorySql.select(query.view()).replace(":account", "credit_account.id")
        .replace(":student", "credit_account.student_id");
    return "select credit_account.student_id,coalesce(l.domain,o.domain) attributed_domain,h.* from (select c.student_id,a.id from ("
        + CourseCreditSql.ACCOUNTS + ") c left join llm.gateway_economic_accounts a on a.student_id=c.student_id"
        + " and a.course_cohort_id=:course and a.kind='STUDENT') credit_account cross join lateral (" + rows + ") h"
        + " left join llm.ai_call_log l on l.id=h.attempt_id and l.course_cohort_id=:course"
        + " and l.economic_operation_id=h.operation_id"
        + " left join llm.gateway_economic_operations o on o.id=h.operation_id and o.account_id=credit_account.id"
        + " where h.at<=:watermark"
        + " and (cast(:student as uuid) is null or credit_account.student_id=:student)";
  }
}
