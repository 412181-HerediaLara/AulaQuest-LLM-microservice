package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ResourceChangedSignals;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.CreditAllocationJournal;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.AccountOpening;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.Credit;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.CreditAmounts;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.CreditOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.CreditPage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.Initialization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.TopUp;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.Reason;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ReasonText;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Inicialización y recargas sobre V91; ninguna autoridad de saldo adicional. */
final class IndividualBudgetCredits {
  /** Página máxima pública. */
  private static final int MAX_PAGE = 100;
  /** Estado terminal de inicialización. */
  private static final String INITIALIZED_STATUS = "READY";
  /** Adaptación JDBC independiente del ordinal. */
  private static final RowMapper<Credit> CREDIT_ROW = (rs, row) -> map(rs);
  /** Reutiliza historia absoluta; los créditos nuevos conservan además su delta. */
  private static final String HISTORY = """
      select a.*, coalesce(credit_delta_usd, allocated_usd
        - coalesce(lag(allocated_usd) over (order by created_at, id), 0)) as delta
      from llm.student_ai_allocation a where course_cohort_id = ? and student_id = ?
      """;
  /** Base propia. */
  private final JdbcTemplate jdbc;
  /** Lock compartido con reparto y consumo. */
  private final EconomicSql sql;
  /** Aperturas y capacidad existente. */
  private final EconomicAccounts accounts;
  /** Auditoría obligatoria; ausente solo en fixtures que no usan crédito. */
  private final AuditLoggingPort audit;

  IndividualBudgetCredits(JdbcTemplate jdbcParam, EconomicSql sqlParam, EconomicAccounts accountsParam, AuditLoggingPort auditParam) {
    jdbc = jdbcParam;
    sql = sqlParam;
    accounts = accountsParam;
    audit = auditParam;
  }

  Initialization initialize(AccountOpening opening, BigDecimal initial, CallerIdentity initiator) {
    requireAudit();
    Objects.requireNonNull(initiator.delegatedUserId(), "authenticated initiator");
    var account = opening.account();
    if (account.kind() != EconomicAccount.Kind.STUDENT) {
      throw new IllegalArgumentException("La asignación inicial exige alumno y cohorte");
    }
    BigDecimal amount = FundsAmount.parse(Objects.requireNonNull(initial, "initial").toPlainString());
    sql.lock(account.courseCohortId());
    if (accounts.opening(account).isEmpty()) {
      accounts.open(opening);
    }
    var status = initialization(account.id());
    if (INITIALIZED_STATUS.equals(status.status())) {
      return status;
    }
    var current = latest(account.courseCohortId(), account.studentId());
    if (!current.isEmpty()) {
      ready(account.id(), amount, current.getFirst().id());
      return initialization(account.id());
    }
    jdbc.update("insert into llm.gateway_economic_initializations(account_id,status,initial_amount_usd)"
        + " values (?, 'PENDING_POOL', ?) on conflict (account_id) do nothing", account.id(), amount);
    BigDecimal originalAmount = jdbc.queryForObject(
        "select initial_amount_usd from llm.gateway_economic_initializations where account_id = ?", BigDecimal.class, account.id());
    if (courseAvailable(account).compareTo(originalAmount) < 0) {
      return initialization(account.id());
    }
    UUID allocationId = UUID.randomUUID();
    // audit_events exige un usuario real: identifica al iniciador autenticado,
    // no a un aprobador. AUTO_INITIAL y actor_service expresan el origen. El journal
    // de procedencia recibe la misma traza real del pedido que disparó la asignación.
    var system = new CallerIdentity("llm-service", initiator.delegatedUserId(), initiator.requestId(), initiator.traceparent());
    new CreditAllocationJournal(jdbc).change(account.courseCohortId(), account.studentId(), originalAmount, allocationId, system);
    jdbc.update("""
        insert into llm.student_ai_allocation
          (id, course_cohort_id, student_id, allocated_usd, source, idempotency_key, actor_service,
           credit_delta_usd, reason, created_at)
        values (?, ?, ?, ?, 'AUTO_INITIAL', ?, 'llm-service', ?, 'Configuración inicial prospectiva', clock_timestamp())
        """, allocationId, account.courseCohortId(), account.studentId(), originalAmount, account.id(), originalAmount);
    ResourceChangedSignals.credits(jdbc, account.courseCohortId());
    ready(account.id(), originalAmount, allocationId);
    audit.record("AI_BUDGET_INITIALIZED", "student-ai-allocation", allocationId, system,
        "{\"account_id\":\"" + account.id() + "\",\"amount_usd\":\"" + originalAmount.toPlainString() + "\"}");
    return initialization(account.id());
  }

  Credit topUp(TopUp command) {
    BigDecimal amount = validated(command);
    sql.lock(command.course());
    var replay = jdbc.query("select *, credit_delta_usd as delta from llm.student_ai_allocation"
        + " where created_by = ? and request_caller = ? and idempotency_key = ?"
        + " and source in ('ADMIN_TOP_UP','PROFESSOR_TOP_UP')",
        CREDIT_ROW, command.actor().delegatedUserId(), command.actor().serviceId(), command.key());
    if (!replay.isEmpty()) {
      Credit original = replay.getFirst();
      if (!original.course().equals(command.course()) || !original.student().equals(command.student())
          || original.deltaUsd().compareTo(amount) != 0 || !Objects.equals(original.reason(), command.reason())) {
        throw EconomicSql.failure(Reason.IDEMPOTENCY_CONFLICT);
      }
      return original;
    }
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, command.course(), command.student());
    var rows = latest(command.course(), command.student());
    BigDecimal before = rows.isEmpty() ? BigDecimal.ZERO : rows.getFirst().totalUsd();
    BigDecimal studentDebt = accounts.studentDebt(account);
    BigDecimal projected = courseAvailable(account).add(studentDebt.min(amount)).subtract(amount);
    if (projected.signum() < 0) {
      throw new BudgetExceededException(courseAvailable(account).max(BigDecimal.ZERO));
    }
    return append(command, amount, before);
  }

  // Asiento de un lote: el llamador ya tiene el lock de la cohorte, su replay
  // durable y la capacidad agregada comprobada, así que no se repiten por
  // alumno.
  Credit topUpWithinCheckedBatch(TopUp command) {
    BigDecimal amount = validated(command);
    var rows = latest(command.course(), command.student());
    return append(command, amount, rows.isEmpty() ? BigDecimal.ZERO : rows.getFirst().totalUsd());
  }

  private BigDecimal validated(TopUp command) {
    requireAudit();
    Objects.requireNonNull(command.actor(), "actor");
    Objects.requireNonNull(command.actor().delegatedUserId(), "actor user");
    Objects.requireNonNull(command.actor().serviceId(), "authenticated caller");
    Objects.requireNonNull(command.key(), "key");
    BigDecimal amount = FundsAmount.parse(command.amountUsd().toPlainString());
    ReasonText.required(command.reason());
    if (amount.signum() <= 0) {
      throw new IllegalArgumentException("La recarga requiere importe positivo y motivo");
    }
    return amount;
  }

  private Credit append(TopUp command, BigDecimal amount, BigDecimal before) {
    BigDecimal total = FundsAmount.parse(before.add(amount).toPlainString());
    UUID id = UUID.randomUUID();
    new CreditAllocationJournal(jdbc).change(command.course(), command.student(), total, id, command.actor());
    jdbc.update("""
        insert into llm.student_ai_allocation
          (id, course_cohort_id, student_id, allocated_usd, source, reason, idempotency_key,
           created_by, request_caller, credit_delta_usd, created_at)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, clock_timestamp())
        """, id, command.course(), command.student(), total, command.admin() ? "ADMIN_TOP_UP" : "PROFESSOR_TOP_UP",
        command.reason(), command.key(), command.actor().delegatedUserId(), command.actor().serviceId(), amount);
    ResourceChangedSignals.credits(jdbc, command.course());
    audit.record("AI_BUDGET_TOP_UP", "student-ai-allocation", id, command.actor(),
        "{\"amount_usd\":\"" + amount.toPlainString() + "\",\"allocated_usd\":\"" + total.toPlainString() + "\"}");
    return latest(command.course(), command.student()).getFirst();
  }

  Initialization initialization(UUID account) {
    return jdbc.query("select status, allocation_id from llm.gateway_economic_initializations where account_id = ?",
        (rs, row) -> new Initialization(account, rs.getString("status"), rs.getObject("allocation_id", UUID.class)), account)
        .stream().findFirst().orElse(new Initialization(account, "UNINITIALIZED", null));
  }

  CreditPage credits(UUID course, UUID student, UUID cursor, int limit) {
    if (limit < 1 || limit > MAX_PAGE) {
      throw new IllegalArgumentException("limit debe estar entre 1 y 100");
    }
    var rows = creditRows(course, student, cursor, limit + 1);
    if (rows.size() <= limit) {
      return new CreditPage(rows, null);
    }
    var items = rows.subList(0, limit);
    return new CreditPage(items, items.getLast().id());
  }

  private List<Credit> creditRows(UUID course, UUID student, UUID cursor, int limit) {
    if (cursor == null) {
      return jdbc.query("select * from (" + HISTORY + ") h order by created_at desc, id desc limit ?",
          CREDIT_ROW, course, student, limit);
    }
    var match = jdbc.query("select id from llm.student_ai_allocation where id = ? and course_cohort_id = ? and student_id = ?",
        (rs, row) -> rs.getObject("id", UUID.class), cursor, course, student);
    if (match.isEmpty()) {
      throw new IllegalArgumentException("Cursor ajeno o inexistente");
    }
    return jdbc.query("select * from (" + HISTORY + ") h where (created_at, id) <"
        + " (select created_at, id from llm.student_ai_allocation where id = ?) order by created_at desc, id desc limit ?",
        CREDIT_ROW, course, student, cursor, limit);
  }

  private List<Credit> latest(UUID course, UUID student) {
    return jdbc.query("select * from (" + HISTORY + ") h order by created_at desc, id desc limit 1",
        CREDIT_ROW, course, student);
  }

  UUID allocationVersion(EconomicAccount account) {
    if (account.studentId() == null) {
      return null;
    }
    return latest(account.courseCohortId(), account.studentId()).stream().map(Credit::id).findFirst().orElse(null);
  }

  private BigDecimal courseAvailable(EconomicAccount student) {
    return accounts.distributable(student.courseCohortId());
  }

  private void ready(UUID account, BigDecimal amount, UUID allocation) {
    jdbc.update("insert into llm.gateway_economic_initializations(account_id,status,initial_amount_usd,allocation_id)"
        + " values (?, 'READY', ?, ?) on conflict (account_id) do update set status = 'READY', allocation_id = excluded.allocation_id",
        account, amount, allocation);
  }

  private void requireAudit() {
    if (audit == null) {
      throw new IllegalStateException("El crédito individual requiere auditoría transaccional");
    }
  }

  private static Credit map(ResultSet rs) throws SQLException {
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, rs.getObject("course_cohort_id", UUID.class),
        rs.getObject("student_id", UUID.class));
    return new Credit(rs.getObject("id", UUID.class), account,
        new CreditAmounts(rs.getBigDecimal("delta"), rs.getBigDecimal("allocated_usd")),
        new CreditOrigin(rs.getString("source"), rs.getObject("created_by", UUID.class), rs.getString("actor_service")),
        rs.getString("reason"), rs.getTimestamp("created_at").toInstant());
  }
}
