package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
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


  /** Resuelve precio físico desconocido sin modificar tarifa o pagador.
   * @param resolution snapshot histórico y referencia auditable */
  void reconcilePrice(PriceResolution resolution);

  /** Corrección explícita de precio inicialmente desconocido.
   * @param attemptId identidad del hecho físico
   * @param price snapshot histórico comprobado
   * @param evidenceReference referencia de evidencia, sin contenido sensible */
  record PriceResolution(UUID attemptId, PriceSnapshot price, String evidenceReference) {
    /** Longitud de la referencia auditable. */
    private static final int MAX_REFERENCE = 128;

    /** No permite resolver sin referencia explícita. */
    public PriceResolution {
      Objects.requireNonNull(attemptId, "attemptId");
      Objects.requireNonNull(price, "price");
      if (evidenceReference == null || evidenceReference.isBlank() || evidenceReference.length() > MAX_REFERENCE
          || evidenceReference.chars().anyMatch(Character::isISOControl)) {
        throw new IllegalArgumentException("Referencia de precio inválida");
      }
    }
  }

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
   * @param deadline instante máximo esperado para recibir evidencia
   * @param organizationId organización del contexto, o {@code null}
   * @param routingReason por dónde salió la llamada, o {@code null} */
  record Request(Operation operation, EconomicLedgerPort.Attempt attempt, Instant deadline, UUID organizationId,
      String routingReason) {
    /** Sin organización ni motivo de enrutamiento en el contexto.
     * @param operationParam correlación raíz
     * @param attemptParam candidato físico
     * @param deadlineParam instante máximo esperado para recibir evidencia */
    public Request(Operation operationParam, EconomicLedgerPort.Attempt attemptParam, Instant deadlineParam) {
      this(operationParam, attemptParam, deadlineParam, null, null);
    }

    /** Sin motivo de enrutamiento en el contexto.
     * @param operationParam correlación raíz
     * @param attemptParam candidato físico
     * @param deadlineParam instante máximo esperado para recibir evidencia
     * @param organizationParam organización del contexto, o {@code null} */
    public Request(Operation operationParam, EconomicLedgerPort.Attempt attemptParam, Instant deadlineParam,
        UUID organizationParam) {
      this(operationParam, attemptParam, deadlineParam, organizationParam, null);
    }

    /** Valida la intención antes del adapter. */
    public Request {
      Objects.requireNonNull(operation, "operation");
      Objects.requireNonNull(attempt, "attempt");
      Objects.requireNonNull(deadline, "deadline");
      deadline = deadline.truncatedTo(ChronoUnit.MICROS);
    }
  }
}
