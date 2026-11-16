package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditEconomyModePort;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.dao.DataAccessException;

/** Admite la solicitud completa antes de clasificar, vectorizar o generar. */
@Component
public final class IndividualBudgetInvocation {
  /** Rechazos fail-closed, con la cohorte y sin datos del alumno. */
  private static final Logger LOGGER = LoggerFactory.getLogger(IndividualBudgetInvocation.class);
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
  /** Modo económico persistido: MANAGED nunca despacha sin débito. */
  private final CreditEconomyModePort economies;

  /** @param budgetsParam crédito
   * @param ledgerParam ledger canónico
   * @param quotesParam precios
   * @param modesParam modo de cohorte
   * @param metersParam observabilidad
   * @param economiesParam modo TRACKING/MANAGED de la cohorte */
  public IndividualBudgetInvocation(IndividualBudgetService budgetsParam, ProviderCostLedgerPort ledgerParam,
      ProviderCostQuotes quotesParam, CourseAiModePort modesParam, MeterRegistry metersParam,
      CreditEconomyModePort economiesParam) {
    budgets = budgetsParam;
    ledger = ledgerParam;
    quotes = quotesParam;
    modes = modesParam;
    meters = metersParam;
    economies = economiesParam;
  }

  /** @return si este despliegue utiliza el nuevo recorrido en vez de tarifas fijas */
  public boolean configured() {
    return budgets.settings().mode() != IndividualBudgetSettings.Mode.OFF;
  }

  /** Una cohorte MANAGED fuera de la configuración ENFORCE, o cuyo modo no se
   * puede leer, también exige la admisión: ahí se rechaza en vez de
   * despachar sin débito.
   * @param course cohorte
   * @return si se requiere la nueva admisión para este flujo */
  public boolean enforces(UUID course) {
    return budgets.settings().enforces(course) || managed(course);
  }

  /** @param course cohorte
   * @return si la cohorte está en MANAGED o su modo no se pudo leer; en ambos
   *     casos ningún despacho del alumno puede salir sin admisión */
  public boolean managed(UUID course) {
    return economy(course) != Economy.UNMANAGED;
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
      var economy = economy(course);
      if (economy == Economy.UNMANAGED) {
        return body.get();
      }
      // Fail-closed: MANAGED salió de ENFORCE por configuración, o no se pudo
      // leer su modo. Sin admisión no hay reserva ni débito: no se despacha.
      meters.counter("llm.gateway.economy.managed.unenforced", "reason", economy.name()).increment();
      LOGGER.warn("Despacho rechazado: cohorte {} sin ENFORCE y economía {}", course, economy);
      throw new StudentBudgetRejected(economy == Economy.MANAGED ? StudentBudgetRejected.Code.AI_PRICING_UNAVAILABLE
          : StudentBudgetRejected.Code.DEPENDENCY_UNAVAILABLE, null);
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
    // Validar precios sin saldo antes de abrir cuentas o conceder crédito.
    // Multidominio vuelve a seleccionar con el saldo posterior a inicializar.
    var initialEnvelope = multidomain ? quotes.multidomainEnvelope(attribution.courseCohortId(), stages)
        : quotes.envelope(attribution.courseCohortId(), stages);
    var initialized = budgets.initializeForInvocation(attribution.courseCohortId(), attribution.userId(), request.actor());
    if (!"READY".equals(initialized.status())) {
      throw new EconomicFailure(EconomicFailure.Reason.INSUFFICIENT_BALANCE);
    }
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, attribution.courseCohortId(), attribution.userId());
    Instant deadline = Instant.now().plus(timeout).plus(LEASE_MARGIN).truncatedTo(ChronoUnit.MICROS);
    var envelope = multidomain ? quotes.multidomainEnvelope(account.courseCohortId(), stages,
        ledger.balance(account).availableUsd().subtract(budgets.settings().minimumAvailableUsd()))
        : initialEnvelope;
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

  private Economy economy(UUID course) {
    if (course == null || economies == null) {
      return Economy.UNMANAGED;
    }
    try {
      return economies.managed(course) ? Economy.MANAGED : Economy.UNMANAGED;
    } catch (DataAccessException unavailable) {
      LOGGER.warn("No se pudo leer el modo económico de la cohorte {}", course, unavailable);
      return Economy.UNKNOWN;
    }
  }

  /** Modo económico persistido, visto desde el despacho. */
  private enum Economy {
    /** Sin checkpoint o en TRACKING: decide solo la configuración (V1). */
    UNMANAGED,
    /** MANAGED: sin admisión no se despacha. */
    MANAGED,
    /** No se pudo leer: se trata como MANAGED. */
    UNKNOWN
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
