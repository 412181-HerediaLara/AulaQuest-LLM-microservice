package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketSalesAvailability;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionAmountException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ReasonText;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Administración financiera aditiva, separada de los DTO informativos. */
@Service
public final class IndividualBudgetService {
  /** Máximo de entradas explícitas admitidas por el contrato masivo. */
  public static final int MAX_BULK_RECIPIENTS = 500;
  /** Ledger canónico del crédito y lectura. */
  private final IndividualBudgetPort budgets;
  /** Inscripción confiable, consultada fuera de la transacción financiera. */
  private final ActiveStudentCheck students;
  /** Modalidad operativa, sin cambiar defaults. */
  private final IndividualBudgetSettings budgetSettings;
  /** Auditoría obligatoria de consultas administrativas. */
  private final AuditLoggingPort audit;
  /** Venta de Créditos en Mercado habilitada por cohorte. */
  private final MarketSalesAvailability marketSales;

  /** Sin canal de Mercado, para fixtures sin Spring.
   * @param budgetsParam crédito existente
   * @param memberships inscripción en Courses
   * @param settingsParam modo
   * @param auditParam auditoría */
  public IndividualBudgetService(IndividualBudgetPort budgetsParam, CourseMembershipPort memberships,
      IndividualBudgetSettings settingsParam, AuditLoggingPort auditParam) {
    this(budgetsParam, memberships, settingsParam, auditParam, new MarketSalesAvailability(course -> false, false));
  }

  /** @param budgetsParam crédito existente
   * @param memberships inscripción en Courses
   * @param settingsParam modo
   * @param auditParam auditoría
   * @param marketSalesParam venta de Créditos en Mercado */
  @Autowired
  public IndividualBudgetService(IndividualBudgetPort budgetsParam, CourseMembershipPort memberships,
      IndividualBudgetSettings settingsParam, AuditLoggingPort auditParam, MarketSalesAvailability marketSalesParam) {
    budgets = budgetsParam;
    students = new ActiveStudentCheck(memberships);
    budgetSettings = settingsParam;
    audit = auditParam;
    marketSales = marketSalesParam;
  }

  /** @param course cohorte
   * @return si Mercado puede vender Créditos de la cohorte (MANAGED y canal
   *     habilitado) */
  public boolean marketSalesEnabled(UUID course) {
    return marketSales.enabled(course);
  }

  /** @param course cohorte
   * @param student alumno ya autorizado por el controller
   * @return proyección consistente, sin crédito automático */
  public IndividualBudgetPort.Snapshot balance(UUID course, UUID student) {
    return budgets.snapshot(new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student));
  }

  /** Snapshot de la bolsa bajo el mismo lock que las recargas.
   * @param course cohorte
   * @return bolsa consistente */
  public IndividualBudgetPort.CoursePoolSnapshot coursePool(UUID course) {
    return budgets.coursePool(course);
  }

  /** Auditoría obligatoria de la nueva lectura de bolsa.
   * @param course cohorte
   * @param actor identidad autenticada */
  public void auditPoolRead(UUID course, CallerIdentity actor) {
    try {
      audit.record("consumption.course-budget.queried", "course-ai-budget", course, actor,
          "{\"course_cohort_id\":\"" + course + "\",\"unit\":\"CREDITS\"}");
    } catch (RuntimeException unavailable) {
      throw new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE, unavailable);
    }
  }

  /** @param course cohorte
   * @param actor identidad del alumno
   * @return su saldo, tras verificar inscripción */
  public IndividualBudgetPort.Snapshot mine(UUID course, CallerIdentity actor) {
    students.require(course, actor.delegatedUserId(), actor);
    return balance(course, actor.delegatedUserId());
  }

  /** Primera operación imputable: valida inscripción antes de abrir una transacción.
   * @param course cohorte
   * @param student alumno autenticado
   * @param actor identidad de origen
   * @return asignación inicial o pendiente de bolsa */
  public IndividualBudgetPort.Initialization initializeForInvocation(UUID course, UUID student, CallerIdentity actor) {
    if (!budgetSettings.enforces(course) || actor == null || !student.equals(actor.delegatedUserId())) {
      throw new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION);
    }
    students.require(course, student, actor);
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    var opening = new EconomicLedgerPort.AccountOpening(account, budgetSettings.activationCutoff(),
        BigDecimal.ZERO, budgetSettings.activationReference());
    return budgets.initialize(opening, budgetSettings.initialAllocationUsd(), actor);
  }

  /** @param course cohorte autorizada
   * @param student destinatario
   * @param input importe, motivo y clave
   * @param actor actor autenticado
   * @param admin autorización ADMIN comprobada
   * @return crédito original en replay */
  public IndividualBudgetPort.Credit topUp(UUID course, UUID student, TopUpInput input, CallerIdentity actor, boolean admin) {
    var amount = FundsAmount.parse(input.amountUsd());
    if (amount.signum() <= 0) {
      throw new InvalidConsumptionAmountException("amount_usd debe ser positivo", null);
    }
    String reason = ReasonText.required(input.reason());
    students.require(course, student, actor);
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    return budgets.topUp(new IndividualBudgetPort.TopUp(account, amount, reason, input.key(), actor, admin));
  }

  /** @param course cohorte autorizada
   * @param studentIds destinatarios
   * @param input importe y motivo
   * @param actor identidad
   * @param admin autoridad comprobada
   * @return resultado confirmado */
  public IndividualBudgetPort.BulkTopUpResult topUpBulk(UUID course, List<UUID> studentIds, TopUpInput input,
      CallerIdentity actor, boolean admin) {
    if (studentIds == null || studentIds.isEmpty() || studentIds.size() > MAX_BULK_RECIPIENTS
        || studentIds.contains(null)) {
      throw new InvalidConsumptionParameterException("student_ids", "student_ids debe contener entre 1 y 500 UUID", null);
    }
    var amount = FundsAmount.parse(input.amountUsd());
    if (amount.signum() <= 0) {
      throw new InvalidConsumptionAmountException("credits debe ser positivo", null);
    }
    String reason = ReasonText.required(input.reason());
    var unique = new ArrayList<>(new LinkedHashSet<>(studentIds));
    unique.sort(UUID::compareTo);
    students.requireAll(course, unique, actor);
    return budgets.topUpBulk(new IndividualBudgetPort.BulkTopUp(course, unique, amount, reason, input.key(), actor, admin));
  }

  /** @param course cohorte autorizada
   * @param student destinatario
   * @param cursor fila previa
   * @param limit tamaño de página
   * @return historial append-only */
  public List<IndividualBudgetPort.Credit> credits(UUID course, UUID student, UUID cursor, int limit) {
    try {
      return budgets.credits(course, student, cursor, limit);
    } catch (IllegalArgumentException invalid) {
      throw new InvalidConsumptionParameterException("pagination", invalid.getMessage(), invalid);
    }
  }

  /** @param course cohorte
   * @param student alumno
   * @param actor administrador o docente validado
   * @param action acción administrativa
   * @throws EconomicFailure si no es posible auditar */
  public void auditRead(UUID course, UUID student, CallerIdentity actor, String action) {
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    try {
      audit.record(action, "student-ai-budget", account.id(), actor,
          "{\"course_cohort_id\":\"" + course + "\",\"student_id\":\"" + student + "\"}");
    } catch (RuntimeException unavailable) {
      throw new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE, unavailable);
    }
  }

  /** @return modo de configuración, no promesa de enforcement para cualquier cohorte */
  public IndividualBudgetSettings settings() {
    return budgetSettings;
  }

  /** @param amountUsd incremento
   * @param reason motivo
   * @param key clave idempotente */
  public record TopUpInput(String amountUsd, String reason, UUID key) { }
}
