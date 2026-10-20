package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionAmountException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ReasonText;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import java.util.List;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Administración financiera aditiva, separada de los DTO informativos. */
@Service
public final class IndividualBudgetService {
  /** Ledger canónico del crédito y lectura. */
  private final IndividualBudgetPort budgets;
  /** Inscripción confiable, consultada fuera de la transacción financiera. */
  private final ActiveStudentCheck students;
  /** Modalidad operativa, sin cambiar defaults. */
  private final IndividualBudgetSettings budgetSettings;
  /** Auditoría obligatoria de consultas administrativas. */
  private final AuditLoggingPort audit;

  /** @param budgetsParam crédito existente
   * @param memberships inscripción en Courses
   * @param settingsParam modo
   * @param auditParam auditoría */
  public IndividualBudgetService(IndividualBudgetPort budgetsParam, CourseMembershipPort memberships,
      IndividualBudgetSettings settingsParam, AuditLoggingPort auditParam) {
    budgets = budgetsParam;
    students = new ActiveStudentCheck(memberships);
    budgetSettings = settingsParam;
    audit = auditParam;
  }

  /** @param course cohorte
   * @param student alumno ya autorizado por el controller
   * @return proyección consistente, sin crédito automático */
  public IndividualBudgetPort.Snapshot balance(UUID course, UUID student) {
    return budgets.snapshot(new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student));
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
