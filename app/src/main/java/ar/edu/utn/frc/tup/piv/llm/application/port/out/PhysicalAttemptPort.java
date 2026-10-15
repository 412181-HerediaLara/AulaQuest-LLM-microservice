package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/** Observación física independiente de tarifas, pagadores y presupuesto operativo. */
public interface PhysicalAttemptPort {
  /** Persiste el intento antes de la red. No sustituye admisión presupuestaria.
   * @param request identidad y metadatos sin secretos
   * @return true solo al crear; un replay false nunca permite reenviar */
  boolean prepare(Request request);

  /** Conserva evidencia real o tardía sin liquidar saldo lógico.
   * @param attemptId identidad estable
   * @param evidence uso y resultado técnico */
  void record(UUID attemptId, PhysicalEvidence evidence);

  /** Marca intentos pendientes vencidos, sin inventar consumo cero.
   * @param limit tamaño acotado
   * @return cantidad actualizada */
  int recoverPhysical(int limit);

  /** Correlación de la operación, independiente de cualquier cuenta.
   * @param id identidad estable compartida por sus candidatos
   * @param function función Gateway
   * @param attribution origen de consumo
   * @param trace correlación técnica */
  record Operation(UUID id, ModelFunction function, AiCallAttribution attribution, LogicalOperation.Trace trace) {
    /** Exige metadatos explícitos sin deducir política económica. */
    public Operation {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(function, "function");
      Objects.requireNonNull(attribution, "attribution");
      Objects.requireNonNull(trace, "trace");
    }
  }

  /** Comando físico; el deadline solo clasifica pendientes, no libera dinero.
   * @param operation correlación raíz
   * @param attempt candidato físico
   * @param deadline instante máximo esperado para recibir evidencia */
  record Request(Operation operation, EconomicLedgerPort.Attempt attempt, Instant deadline) {
    /** Valida la intención antes del adapter. */
    public Request {
      Objects.requireNonNull(operation, "operation");
      Objects.requireNonNull(attempt, "attempt");
      Objects.requireNonNull(deadline, "deadline");
      deadline = deadline.truncatedTo(ChronoUnit.MICROS);
    }
  }
}
