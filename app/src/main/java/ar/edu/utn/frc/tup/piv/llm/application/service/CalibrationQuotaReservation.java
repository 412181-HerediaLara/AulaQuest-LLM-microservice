package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunFailurePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/** Reserva, consume y libera la cuota agregada del evaluador de una corrida de
 * calibración. */
final class CalibrationQuotaReservation {
  /** Logger para fallas al liberar una reserva. */
  private static final Logger LOG = LoggerFactory.getLogger(CalibrationQuotaReservation.class);
  /** Timeout de cada invocación al proveedor, en segundos, usado para reservar tiempo. No es el timeout
   * configurable de la llamada (`llm.calibration.call-timeout-ms`, {@code RealCalibrationExecutor}). */
  private static final int EVALUATION_TIMEOUT_SECONDS = 90;
  /** Margen adicional del lease para guardar margen de cierre y conciliación. */
  private static final int RESERVATION_LEASE_BUFFER_SECONDS = 60;
  /** Reserva preventiva conservadora por caso para prompt y respuesta. */
  private static final long RESERVED_TOKENS_PER_CASE = 4_000;
  /** Costo preventivo fijo por invocación; el gateway no expone costo real. */
  private static final double RESERVED_COST_USD_PER_CASE = 0.01;

  /** Puerto de cuota agregada. */
  private final GatewayBudgetPort budget;
  /** Corridas, para cerrar una corrida cuya reserva se rechaza. */
  private final CalibrationRunFailurePort runs;
  /** Cierra la corrida y publica CALIBRATION_RUN_FAILED; nulo cierra sin publicar. */
  private final CalibrationResultPublisher publisher;

  /** @param budgetParam puerto de cuota agregada
   * @param runsParam repositorio de corridas de calibración */
  CalibrationQuotaReservation(
      GatewayBudgetPort budgetParam, CalibrationRunFailurePort runsParam) {
    this(budgetParam, runsParam, null);
  }

  /** @param budgetParam puerto de cuota agregada
   * @param runsParam repositorio de corridas de calibración
   * @param publisherParam cierre con evento; nulo cierra sin publicar */
  CalibrationQuotaReservation(GatewayBudgetPort budgetParam,
      CalibrationRunFailurePort runsParam, CalibrationResultPublisher publisherParam) {
    this.budget = budgetParam;
    this.runs = runsParam;
    this.publisher = publisherParam;
  }

  /** @param calls cantidad de llamadas al proveedor (casos × repeticiones)
   * @return costo preventivo total, en USD */
  static double costOf(int calls) {
    return RESERVED_COST_USD_PER_CASE * calls;
  }

  /** Intenta reservar cuota; si se rechaza, cierra la corrida con su motivo.
   * @param runId corrida a ejecutar
   * @param courseId curso/cohorte propietario de la reserva
   * @param caseCount cantidad de llamadas al proveedor que ejecutará la corrida (casos × repeticiones)
   * @return si puede avanzar y la reserva obtenida, si la hubo */
  Attempt reserve(UUID runId, UUID courseId, int caseCount) {
    // V72/V76 budgets are keyed by course-cohort. PLATFORM has no cohort,
    // so it remains outside this enforcement scope.
    if (courseId == null) {
      return new Attempt(true, null);
    }
    // Reserve a conservative 4k tokens and USD 0.01 per case; provider
    // replies expose token counts but not a reliable price at this layer.
    var request =
        new GatewayBudgetPort.ReservationRequest(
            ModelFunction.EVALUATOR,
            null,
            runId,
            courseId,
            caseCount,
            RESERVED_TOKENS_PER_CASE * caseCount,
            costOf(caseCount),
            Instant.now()
                .plusSeconds(
                    (long) EVALUATION_TIMEOUT_SECONDS * caseCount
                        + RESERVATION_LEASE_BUFFER_SECONDS),
            MDC.get(TraceContext.REQUEST_ID_MDC_KEY),
            MDC.get(TraceContext.TRACEPARENT_MDC_KEY));
    try {
      var reservation = budget.reserve(request);
      if (reservation.status() == ar.edu.utn.frc.tup.piv.llm.domain.gateway.BudgetReservation.Status.CONSUMED) {
        return new Attempt(false, reservation.reservationId());
      }
      return new Attempt(true, reservation.reservationId());
    } catch (BudgetExceededException rejected) {
      fail(
          runId,
          courseId,
          "QUOTA_EXCEEDED",
          "La cuota agregada del evaluador no permite iniciar la calibración.");
    } catch (EvaluatorUnavailableException unavailable) {
      fail(
          runId,
          courseId,
          "EVALUATOR_UNAVAILABLE",
          "El evaluador no está disponible para iniciar la calibración.");
    }
    return new Attempt(false, null);
  }

  /** Applies measured usage to a previously accepted reservation.
   * @param reservationId reservation to consume
   * @param usage measured usage for the completed run */
  void consume(UUID reservationId, GatewayBudgetPort.Usage usage) {
    budget.consume(reservationId, usage);
  }

  /** Libera la reserva sin propagar una falla de liberación.
   * @param runId corrida a la que pertenece
   * @param reservationId reserva a liberar */
  void release(UUID runId, UUID reservationId) {
    try {
      budget.release(reservationId);
    } catch (RuntimeException releaseFailure) {
      LOG.warn(
          "Could not release calibration budget reservation for run {}",
          runId,
          releaseFailure);
    }
  }

  private void fail(UUID runId, UUID courseId, String code, String detail) {
    if (publisher == null) {
      runs.fail(runId, code, detail);
    } else {
      publisher.failAndPublish(runId, courseId, code, detail);
    }
    runs.refreshStability(runId);
  }

  /** Resultado de intentar reservar cuota.
   * @param proceed si la corrida puede avanzar
   * @param reservationId reserva obtenida, o nulo si no hizo falta */
  record Attempt(boolean proceed, UUID reservationId) { }
}
