package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CourseCreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCreditQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Balance;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditRosterQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditHistoryQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.PlatformCreditQuery;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Cohorte y alumno comparten el mismo snapshot, sin bloquear liquidaciones. */
@Repository
public class JdbcCourseCreditQueryAdapter implements CourseCreditQueryPort {
  /** Transacciones cortas de reporte. */
  private static final int TIMEOUT_SECONDS = 10;
  /** JDBC propio. */
  private final NamedParameterJdbcTemplate jdbc;
  /** Lectura individual canónica dentro de esta transacción. */
  private final JdbcCreditQueryAdapter individuals;
  /** Organización confiable del llamador. */
  private final OrganizationScopeContext organizations;
  /** Snapshot por respuesta. */
  private final TransactionTemplate reads;

  /** @param jdbcParam JDBC
   * @param individualsParam lectura canónica
   * @param manager transacciones
   * @param organizationsParam contexto de organización */
  public JdbcCourseCreditQueryAdapter(NamedParameterJdbcTemplate jdbcParam, JdbcCreditQueryAdapter individualsParam,
      PlatformTransactionManager manager, OrganizationScopeContext organizationsParam) {
    jdbc = jdbcParam;
    individuals = individualsParam;
    organizations = organizationsParam;
    reads = new TransactionTemplate(manager);
    reads.setReadOnly(true);
    reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    reads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    reads.setTimeout(TIMEOUT_SECONDS);
  }

  /** {@inheritDoc} */
  @Override
  public CourseCreditReadModel summary(CourseCreditQuery query) {
    return reads.execute(status -> {
      var totals = cosmetic().active() ? CosmeticCreditReads.totals(cosmetic().course(query.course()).values())
          : totals(CourseCreditSql.TOTALS, params(query));
      return new CourseCreditReadModel(query.course(), now(), totals, physical(query));
    });
  }

  /** {@inheritDoc} */
  @Override
  public CourseCreditReadModel.Platform platformSummary(PlatformCreditQuery query) {
    return reads.execute(status -> {
      UUID organization = organizations.organizationFilter();
      var totals = cosmetic().active() ? CosmeticCreditReads.totals(cosmetic().organization(organization).values())
          : totals(CourseCreditSql.PLATFORM_TOTALS, new MapSqlParameterSource("organization", organization));
      var activity = period(new MapSqlParameterSource("organization", organization), query.period(), query.granularity());
      var summary = new CourseCreditReadModel(null, now(), totals, physical(CourseCreditSql.PLATFORM_PHYSICAL, activity));
      return new CourseCreditReadModel.Platform(summary, physical(CourseCreditSql.PLATFORM_WITHOUT_COHORT, activity).totals());
    });
  }

  private CourseCreditReadModel.FinancialTotals totals(String sql, MapSqlParameterSource params) {
    return jdbc.queryForObject(sql, params, (rs, row) ->
        new CourseCreditReadModel.FinancialTotals(finance(rs), rs.getBigDecimal("debt"),
            rs.getBigDecimal("shortfall"), rs.getLong("accounts")));
  }

  /** {@inheritDoc} */
  @Override
  public CourseCreditReadModel.Student student(CourseCreditQuery query) {
    return reads.execute(status -> studentWithin(query));
  }

  /** {@inheritDoc} */
  @Override
  public CourseCreditReadModel.Students students(CourseCreditQuery query) {
    return reads.execute(status -> {
      Instant observed = now();
      String binding = CreditPageCursor.binding("students|" + query.course() + "|" + query.period() + "|" + query.granularity());
      var position = CreditPageCursor.decode(query.cursor(), binding, observed);
      List<UUID> candidates = candidates(query, position);
      boolean more = candidates.size() > query.limit();
      var page = more ? candidates.subList(0, query.limit()) : candidates;
      var items = new ArrayList<CourseCreditReadModel.Student>();
      for (UUID student : page) {
        items.add(studentWithin(new CourseCreditQuery(query.course(), student, query.period(), query.granularity(),
            query.view(), query.page())));
      }
      String cursor = more ? CreditPageCursor.encode(binding, new CreditPageCursor.Position(position.watermark(),
          position.watermark(), page.getLast().toString())) : null;
      return new CourseCreditReadModel.Students(observed, List.copyOf(items), cursor, 0);
    });
  }

  /** {@inheritDoc} */
  @Override
  public CourseCreditReadModel.RosterPage rosterPage(CourseCreditQuery query, CourseCreditRosterQuery page,
      List<CourseCreditReadModel.RosterMember> members) {
    return reads.execute(status -> {
      var result = new CourseCreditRosterReader(jdbc, cosmetic()).page(page, members, params(query), query.course());
      var items = result.items().stream().map(row -> new CourseCreditReadModel.RosterEntry(row.id(),
          row.hasRecord() ? studentWithin(new CourseCreditQuery(query.course(), row.id(), query.period(),
              query.granularity(), query.view(), query.page())) : null)).toList();
      return new CourseCreditReadModel.RosterPage(items, result.total());
    });
  }

  /** {@inheritDoc} */
  @Override
  public CourseCreditReadModel.History history(CourseCreditQuery query) {
    return reads.execute(status -> cosmetic().active() ? cosmeticHistory(query, now())
        : new CourseCreditHistoryReader(jdbc).history(query, now()));
  }

  // Mismo binding que CourseCreditHistoryReader; solo movimientos, sin reservas.
  private CourseCreditReadModel.History cosmeticHistory(CourseCreditQuery query, Instant observed) {
    String binding = CreditPageCursor.binding("cohort-history|" + query.course() + "|" + query.student()
        + "|" + query.view() + "|" + query.period());
    var rows = new ArrayList<CourseCreditReadModel.Movement>();
    if (query.view() == CreditHistoryQuery.View.MOVEMENTS) {
      var folds = query.student() == null ? cosmetic().course(query.course())
          : Map.of(new CosmeticCreditReads.Key(query.course(), query.student()),
              cosmetic().account(CreditReadModel.studentAccount(query.course(), query.student())));
      folds.forEach((key, result) -> CosmeticCreditReads.movements(result)
          .forEach(row -> rows.add(new CourseCreditReadModel.Movement(key.student(), row.domain(), row))));
    }
    rows.sort((left, right) -> CosmeticCreditReads.NEWEST_FIRST.compare(left.movement(), right.movement()));
    var page = CosmeticCreditPage.page(rows, new CosmeticCreditPage.Keys<>(row -> row.movement().at(),
        row -> row.movement().id()), new CosmeticCreditPage.Request(binding, query.cursor(), query.period(), query.limit()),
        observed);
    return new CourseCreditReadModel.History(observed, page.items(), page.nextCursor());
  }

  private CosmeticCreditReads cosmetic() {
    return individuals.cosmeticReads();
  }

  private List<UUID> candidates(CourseCreditQuery query, CreditPageCursor.Position position) {
    var params = params(query).addValue("watermark", Timestamp.from(position.watermark())).addValue("limit", query.limit() + 1);
    String source = "select * from (" + CourseCreditSql.CANDIDATES + ") candidates where first_seen<=:watermark";
    if (position.id() != null) {
      try {
        UUID.fromString(position.id());
      } catch (IllegalArgumentException malformed) {
        throw new InvalidConsumptionParameterException("cursor", "Cursor inválido", malformed);
      }
      params.addValue("after_id", position.id());
      Integer found = jdbc.queryForObject("select count(*) from (" + source
          + ") previous where student_id::text=:after_id", params, Integer.class);
      if (found == null || found != 1) {
        throw CreditPageCursor.invalid();
      }
      source += " and student_id::text>:after_id";
    }
    return jdbc.query(source + " order by student_id::text limit :limit", params,
        (rs, row) -> rs.getObject("student_id", UUID.class));
  }

  private CourseCreditReadModel.Student studentWithin(CourseCreditQuery query) {
    var account = CreditReadModel.studentAccount(query.course(), query.student());
    var finance = individuals.summaryWithin(account, query.period());
    return new CourseCreditReadModel.Student(finance, physical(query));
  }

  private CourseCreditReadModel.PhysicalReport physical(CourseCreditQuery query) {
    return physical(CourseCreditSql.PHYSICAL, params(query));
  }

  private CourseCreditReadModel.PhysicalReport physical(String sql, MapSqlParameterSource params) {
    var total = new ArrayList<CourseCreditReadModel.PhysicalStats>();
    var domains = new ArrayList<CourseCreditReadModel.Group>();
    var periods = new ArrayList<CourseCreditReadModel.Group>();
    jdbc.query(sql, params, rs -> {
      var group = new CourseCreditReadModel.Group(rs.getString("domain"), statistics(rs));
      switch (rs.getString("dimension")) {
        case "DOMAIN" -> domains.add(group);
        case "PERIOD" -> periods.add(new CourseCreditReadModel.Group(rs.getString("period_start"), group.totals()));
        default -> total.add(group.totals());
      }
    });
    return new CourseCreditReadModel.PhysicalReport(total.getFirst(), List.copyOf(domains), List.copyOf(periods));
  }

  private static CourseCreditReadModel.PhysicalStats statistics(ResultSet rs) throws SQLException {
    var tokens = new CreditReadModel.Tokens(rs.getLong("attempts"), rs.getObject("input", Long.class),
        rs.getObject("output", Long.class), rs.getLong("known_input"), rs.getLong("known_output"));
    var flags = new CreditReadModel.UsageFlags(rs.getBoolean("estimates"), rs.getBoolean("legacy"),
        rs.getLong("partial"), rs.getLong("unknown"), rs.getLong("pending"));
    return new CourseCreditReadModel.PhysicalStats(new CreditReadModel.Usage(tokens, flags), rs.getBigDecimal("cost"),
        rs.getBigDecimal("known_cost"), rs.getLong("reported"), rs.getLong("estimated_costs"), rs.getLong("unknown_costs"));
  }

  private static CreditReadModel.Finance finance(ResultSet rs) throws SQLException {
    var balance = new Balance(rs.getBigDecimal("allocated"), rs.getBigDecimal("historical"),
        rs.getBigDecimal("settled"), rs.getBigDecimal("reserved"), true);
    var evidence = new CreditReadModel.FinancialEvidence(rs.getBigDecimal("top_ups"), rs.getBigDecimal("adjustments"),
        rs.getBoolean("estimated"), rs.getBoolean("partial"), rs.getLong("pending"));
    return new CreditReadModel.Finance(balance, "AGGREGATED", evidence);
  }

  private static MapSqlParameterSource params(CourseCreditQuery query) {
    var params = new MapSqlParameterSource("course", query.course()).addValue("student", query.student());
    return period(params, query.period(), query.granularity());
  }

  private static MapSqlParameterSource period(MapSqlParameterSource params, ConsumptionFilter period,
      Granularity granularity) {
    if (period != null) {
      params.addValue("from", Timestamp.from(period.fromInstant()))
          .addValue("until", Timestamp.from(period.toExclusiveInstant()));
    }
    return params.addValue("granularity", granularity.wire());
  }

  private Instant now() {
    return jdbc.queryForObject("select statement_timestamp()", new MapSqlParameterSource(), Timestamp.class).toInstant();
  }
}
