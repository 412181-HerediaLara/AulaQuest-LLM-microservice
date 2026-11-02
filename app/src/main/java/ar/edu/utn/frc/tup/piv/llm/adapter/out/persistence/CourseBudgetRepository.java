package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.CourseBudgetEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.CoursePool;
import ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.CreditAllocationJournal;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.CreditLegacyBudgetJournal;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

/** Bolsa por curso y asignaciones por alumno, ambas append-only.
 * Las filas se fechan con {@code clock_timestamp()} al insertar, bajo el lock
 * del curso: {@code now()} es el inicio de la transaccion y podria ordenar
 * mal dos escrituras seguidas. */
@Repository
public class CourseBudgetRepository implements CourseBudgetPort {
  /** Columnas de una version del total del curso. */
  private static final String BUDGET_COLUMNS =
      "id, course_cohort_id, version, total_usd, created_by, created_at";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Procedencia del total legacy, en la misma transacción. */
  private final CreditLegacyBudgetJournal budgetJournal;
  /** Procedencia de cada asignación, en la misma transacción. */
  private final CreditAllocationJournal allocationJournal;

  /** @param jdbcParam acceso JDBC */
  public CourseBudgetRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
    this.budgetJournal = new CreditLegacyBudgetJournal(jdbcParam);
    this.allocationJournal = new CreditAllocationJournal(jdbcParam);
  }

  /** {@inheritDoc} */
  @Override
  public void lockCourse(UUID courseCohortId) {
    RowCallbackHandler ignore = rs -> { };
    jdbc.query(
        "select pg_advisory_xact_lock(hashtextextended(?, 0))", ignore, courseCohortId.toString());
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CourseBudgetEntry> latestBudget(UUID courseCohortId) {
    return jdbc
        .query(
            "select " + BUDGET_COLUMNS
                + " from llm.course_ai_budget where course_cohort_id = ?"
                + " order by version desc limit 1",
            (rs, row) -> budget(rs),
            courseCohortId)
        .stream()
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean requiresContributionCommand(UUID courseCohortId) {
    return Boolean.TRUE.equals(jdbc.queryForObject("""
        select exists(select 1 from llm.credit_economy_cohorts c
          join llm.credit_funding_sources s on s.course_cohort_id=c.course_cohort_id
          where c.course_cohort_id=? and c.mode='MANAGED' and s.kind='TEACHER' and s.approval='APPROVED')
        """, Boolean.class, courseCohortId));
  }

  /** {@inheritDoc} */
  @Override
  public UUID appendBudget(
      UUID courseCohortId, int version, BigDecimal totalUsd, String reason, CallerIdentity actor) {
    UUID id = UUID.randomUUID();
    UUID createdBy = Objects.requireNonNull(actor.delegatedUserId(), "createdBy");
    // credit_commands: registra el servicio, el humano va en actor_user_id
    // y la correlación es la del pedido real, nunca derivada de la fila.
    budgetJournal.change(courseCohortId, totalUsd, id, reason,
        new CallerIdentity("llm-service", createdBy, actor.requestId(), actor.traceparent()));
    jdbc.update(
        "insert into llm.course_ai_budget (id, course_cohort_id, version, total_usd, reason,"
            + " created_by, created_at) values (?, ?, ?, ?, ?, ?, clock_timestamp())",
        id,
        courseCohortId,
        version,
        totalUsd,
        reason,
        createdBy);
    return id;
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, BigDecimal> latestAllocations(UUID courseCohortId) {
    Map<UUID, BigDecimal> latest = new HashMap<>();
    jdbc.query(
        "select distinct on (student_id) student_id, allocated_usd"
            + " from llm.student_ai_allocation where course_cohort_id = ?"
            + " order by student_id, created_at desc, id desc",
        rs -> {
          latest.put(rs.getObject("student_id", UUID.class), rs.getBigDecimal("allocated_usd"));
        },
        courseCohortId);
    return latest;
  }

  /** {@inheritDoc} */
  @Override
  public Set<UUID> allocationCourses(UUID author, UUID key) {
    return Set.copyOf(jdbc.queryForList("select distinct course_cohort_id from llm.student_ai_allocation"
        + " where created_by = ? and idempotency_key = ? and source = 'PROFESSOR_ASSIGNMENT'", UUID.class, author, key));
  }

  /** {@inheritDoc} */
  @Override
  public void appendAllocations(String source, List<NewAllocation> allocations) {
    for (NewAllocation allocation : allocations) {
      appendAllocation(source, allocation);
    }
  }

  private void appendAllocation(String source, NewAllocation allocation) {
      UUID id = UUID.randomUUID();
      allocationJournal.change(allocation.courseCohortId(), allocation.studentId(), allocation.allocatedUsd(), id,
          allocation.actor());
      jdbc.update(
          "insert into llm.student_ai_allocation (id, course_cohort_id, student_id, allocated_usd,"
              + " source, reason, idempotency_key, created_by, created_at)"
              + " values (?, ?, ?, ?, ?, ?, ?, ?, clock_timestamp())",
          id,
          allocation.courseCohortId(),
          allocation.studentId(),
          allocation.allocatedUsd(),
          source,
          allocation.reason(),
          allocation.idempotencyKey(),
          allocation.createdBy());
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, CoursePool> poolsOf(Collection<UUID> courseCohortIds) {
    Map<UUID, CoursePool> pools = new HashMap<>();
    jdbc.query(
        connection -> {
          var statement =
              connection.prepareStatement(
                  "select c.id as course_cohort_id, coalesce((select b.total_usd"
                      + " from llm.course_ai_budget b where b.course_cohort_id = c.id"
                      + " order by b.version desc limit 1), 0) as total_usd,"
                      + " coalesce((select sum(t.allocated_usd) from (select distinct on"
                      + " (s.student_id) s.allocated_usd from llm.student_ai_allocation s"
                      + " where s.course_cohort_id = c.id order by s.student_id,"
                      + " s.created_at desc, s.id desc) t), 0) as allocated_usd from unnest(?) as c(id)");
          statement.setArray(1, connection.createArrayOf("uuid", courseCohortIds.toArray()));
          return statement;
        },
        (RowCallbackHandler)
            rs -> {
              pools.put(
                  rs.getObject("course_cohort_id", UUID.class),
                  new CoursePool(rs.getBigDecimal("total_usd"), rs.getBigDecimal("allocated_usd")));
            });
    return pools;
  }

  private static CourseBudgetEntry budget(ResultSet rs) throws SQLException {
    return new CourseBudgetEntry(
        rs.getObject("id", UUID.class),
        rs.getObject("course_cohort_id", UUID.class),
        rs.getInt("version"),
        rs.getBigDecimal("total_usd"),
        rs.getObject("created_by", UUID.class),
        rs.getTimestamp("created_at").toInstant());
  }
}
