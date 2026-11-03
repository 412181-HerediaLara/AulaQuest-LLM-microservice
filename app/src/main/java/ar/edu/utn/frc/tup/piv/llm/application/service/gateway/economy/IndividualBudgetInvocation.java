package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.IndividualBudgetService;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.dao.DataAccessException;

/** Admite la solicitud completa antes de clasificar, vectorizar o generar. */
@Component
public final class IndividualBudgetInvocation {
  /** Margen del permiso durable frente al timeout lógico. */
  private static final Duration LEASE_MARGIN = Duration.ofSeconds(5);
  /** Respeta el máximo técnico del ledger. */
  private static final Duration MAX_TIMEOUT = Duration.ofSeconds(295);
  /** Crédito, pertenencia y configuración explícita. */
  private final IndividualBudgetService budgets;
  /** Mismo ledger físico y económico. */
  private final ProviderCostLedgerPort ledger;
  /** Cotizaciones sin fallback de proveedor. */
  private final ProviderCostQuotes quotes;
  /** IA habilitada por Courses. */
  private final CourseAiModePort modes;
  /** Métricas sin etiquetas de alumno o cuenta. */
  private final MeterRegistry meters;

  /** @param budgetsParam crédito
   * @param ledgerParam ledger canónico
   * @param quotesParam precios
   * @param modesParam modo de cohorte
   * @param metersParam observabilidad */
  public IndividualBudgetInvocation(IndividualBudgetService budgetsParam, ProviderCostLedgerPort ledgerParam,
      ProviderCostQuotes quotesParam, CourseAiModePort modesParam, MeterRegistry metersParam) {
    budgets = budgetsParam;
    ledger = ledgerParam;
    quotes = quotesParam;
    modes = modesParam;
    meters = metersParam;
  }

  /** @return si este despliegue utiliza el nuevo recorrido en vez de tarifas fijas */
  public boolean configured() {
    return budgets.settings().mode() != IndividualBudgetSettings.Mode.OFF;
  }

  /** @param course cohorte
   * @return si se requiere la nueva admisión para este flujo */
  public boolean enforces(UUID course) {
    return budgets.settings().enforces(course);
  }

  /** @param <T> respuesta existente
   * @param request identidad confiable
   * @param timeout plazo de solicitud
   * @param stages etapas habilitadas
   * @param body flujo completo
   * @return respuesta, sin absorber rechazos económicos */
  public <T> T invoke(LogicalInvocationRequest request, Duration timeout, List<ModelFunction> stages, Supplier<T> body) {
    return invokeUsing(request, timeout, stages, body, false);
  }

  /** @param <T> respuesta
   * @param request identidad RAG/agente
   * @param timeout plazo
   * @param stages etapas
   * @param body flujo completo
   * @return respuesta; selección cotizable sin alterar Tutor */
  public <T> T invokeMultidomain(LogicalInvocationRequest request, Duration timeout, List<ModelFunction> stages, Supplier<T> body) {
    return invokeUsing(request, timeout, stages, body, true);
  }

  private <T> T invokeUsing(LogicalInvocationRequest request, Duration timeout, List<ModelFunction> stages,
      Supplier<T> body, boolean multidomain) {
    var course = request.attribution().courseCohortId();
    if (!budgets.settings().enforces(course)) {
      return body.get();
    }
    try {
      return protectedInvoke(request, timeout, stages, body, multidomain);
    } catch (EconomicFailure failure) {
      meters.counter("llm.gateway.economy.admission.rejected", "reason", failure.reason().name()).increment();
      throw rejected(failure);
    } catch (DataAccessException unavailable) {
      throw new StudentBudgetRejected(StudentBudgetRejected.Code.DEPENDENCY_UNAVAILABLE, unavailable);
    }
  }

  private <T> T protectedInvoke(LogicalInvocationRequest request, Duration timeout,
      List<ModelFunction> stages, Supplier<T> body, boolean multidomain) {
    if (timeout.isNegative() || timeout.isZero() || timeout.compareTo(MAX_TIMEOUT) > 0
        || !modes.modeOf(request.attribution().courseCohortId()).allowsAiSpend()) {
      throw new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION);
    }
    var attribution = request.attribution();
    var trace = requireTrace(request);
    // Tutor puede validar su sobre sin abrir una cuenta. Una configuración de
    // precios inválida no debe crear crédito aunque el despacho falle cerrado.
    // Multidominio conserva la selección según saldo posterior a inicializar.
    var tutorEnvelope = multidomain ? null : quotes.envelope(attribution.courseCohortId(), stages);
    var initialized = budgets.initializeForInvocation(attribution.courseCohortId(), attribution.userId(), request.actor());
    if (!"READY".equals(initialized.status())) {
      throw new EconomicFailure(EconomicFailure.Reason.INSUFFICIENT_BALANCE);
    }
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, attribution.courseCohortId(), attribution.userId());
    Instant deadline = Instant.now().plus(timeout).plus(LEASE_MARGIN).truncatedTo(ChronoUnit.MICROS);
    var envelope = multidomain ? quotes.multidomainEnvelope(account.courseCohortId(), stages,
        ledger.balance(account).availableUsd().subtract(budgets.settings().minimumAvailableUsd()))
        : tutorEnvelope;
    var terms = new ProviderCostLedgerPort.RequestTerms(envelope,
        budgets.settings().minimumAvailableUsd(), deadline);
    var admitted = ledger.begin(new ProviderCostLedgerPort.Request(account, request.key(), attribution, terms, trace));
    if (admitted.claim() == null) {
      throw new EconomicFailure(EconomicFailure.Reason.OPERATION_CLOSED);
    }
    var session = new ProviderCostSession(ledger, admitted.claim(), deadline, multidomain);
    try {
      return ProviderCostScope.with(session, () -> {
        T result = body.get();
        session.throwIfRejected();
        return result;
      });
    } finally {
      session.finish();
    }
  }

  private static LogicalOperation.Trace requireTrace(LogicalInvocationRequest request) {
    try {
      return new LogicalOperation.Trace(request.actor().requestId(), request.actor().traceparent());
    } catch (IllegalArgumentException invalid) {
      throw new StudentBudgetRejected(StudentBudgetRejected.Code.DEPENDENCY_UNAVAILABLE, invalid);
    }
  }

  private static StudentBudgetRejected rejected(EconomicFailure failure) {
    StudentBudgetRejected.Code code = switch (failure.reason()) {
      case INSUFFICIENT_BALANCE -> StudentBudgetRejected.Code.AI_BALANCE_EXHAUSTED;
      case MISSING_CONFIGURATION -> StudentBudgetRejected.Code.AI_PRICING_UNAVAILABLE;
      case IDEMPOTENCY_CONFLICT, OPERATION_CLOSED, STALE_CLAIM, ATTEMPT_IN_FLIGHT -> StudentBudgetRejected.Code.OPERATION_UNAVAILABLE;
      default -> StudentBudgetRejected.Code.DEPENDENCY_UNAVAILABLE;
    };
    return new StudentBudgetRejected(code, failure);
  }
}
