package ar.edu.utn.frc.tup.piv.llm.domain.inference;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/** @param key identidad de la operación (inmutable; cambia por la máquina)
 * @param requestHash hash del cuerpo pedido
 * @param status estado de ejecución
 * @param payload pedido a despachar; {@code null} una vez terminada
 * @param detail motivo de espera o de fallo, salida original y errores
 * @param cost gasto, separado de la ejecución */
public record InferenceOperation(InferenceKey key, String requestHash, InferenceStatus status,
    Payload payload, Detail detail, InferenceCost cost) {
  /** Sin espera ni fallo ni salida. */
  private static final Detail EMPTY = new Detail(null, null, null, List.of());

  /** Exige identidad, hash, estado y gasto; el pedido solo si no terminó. */
  public InferenceOperation {
    if (key == null || requestHash == null || requestHash.isBlank() || status == null || cost == null) {
      throw new IllegalArgumentException("key, request hash, status and cost are required");
    }
    if (!status.terminal() && payload == null) {
      throw new IllegalArgumentException("a live operation keeps its request");
    }
    detail = Objects.requireNonNullElse(detail, EMPTY);
  }

  /** @param key identidad
   * @param requestHash hash del cuerpo
   * @param payload pedido
   * @return operación recién aceptada, sin gasto */
  public static InferenceOperation accepted(InferenceKey key, String requestHash, Payload payload) {
    return new InferenceOperation(key, requestHash, InferenceStatus.ACCEPTED, payload, EMPTY, InferenceCost.NONE);
  }

  /** @param reason por qué espera
   * @return la operación en espera */
  public InferenceOperation waiting(WaitReason reason) {
    return next(InferenceStatus.WAITING, new Detail(reason, null, null, List.of()), cost);
  }

  /** @return la operación despachada; se guarda antes de enviarla */
  public InferenceOperation dispatched() {
    return next(InferenceStatus.DISPATCHED, EMPTY, cost);
  }

  /** @param output salida original del modelo
   * @param charged gasto confirmado
   * @return la operación completada */
  public InferenceOperation completed(String output, InferenceCost charged) {
    return next(InferenceStatus.COMPLETED, new Detail(null, null, output, List.of()), charged);
  }

  /** @param failure motivo, salida original y errores por ruta
   * @param spent gasto de la ejecución fallida
   * @return la operación fallida */
  public InferenceOperation failed(Detail failure, InferenceCost spent) {
    if (failure == null || failure.failureReason() == null) {
      throw new IllegalArgumentException("a failed operation needs its reason");
    }
    return next(InferenceStatus.FAILED, failure, spent);
  }

  /** @return la operación con resultado incierto y gasto estimado incierto */
  public InferenceOperation outcomeUnknown() {
    return next(InferenceStatus.OUTCOME_UNKNOWN, EMPTY, InferenceCost.uncertain(payload.estimatedUsd()));
  }

  /** @return la operación cancelada, sin gasto */
  public InferenceOperation cancelled() {
    return next(InferenceStatus.CANCELLED, EMPTY, InferenceCost.NONE);
  }

  private InferenceOperation next(InferenceStatus target, Detail nextDetail, InferenceCost nextCost) {
    InferenceStateMachine.require(status, target);
    return new InferenceOperation(key, requestHash, target, target.terminal() ? null : payload, nextDetail, nextCost);
  }

  /** @param instructions instrucciones del llamador
   * @param input datos a evaluar
   * @param outputSchema esquema JSON de la salida (subconjunto propio)
   * @param estimatedUsd costo estimado, para reservar presupuesto */
  public record Payload(String instructions, String input, String outputSchema, BigDecimal estimatedUsd) {

    /** Exige esquema y un costo estimado no negativo. */
    public Payload {
      if (outputSchema == null || outputSchema.isBlank() || estimatedUsd == null || estimatedUsd.signum() < 0) {
        throw new IllegalArgumentException("output schema and a non-negative estimate are required");
      }
    }
  }

  /** @param waitReason por qué espera, o {@code null}
   * @param failureReason por qué falló, o {@code null}
   * @param output salida original del modelo, sin reparar, o {@code null}
   * @param violations errores de validación por ruta */
  public record Detail(WaitReason waitReason, FailureReason failureReason, String output,
      List<SchemaViolation> violations) {

    /** Copia inmutable de los errores. */
    public Detail {
      violations = List.copyOf(Objects.requireNonNullElse(violations, List.of()));
    }
  }

  /** Por qué una operación aceptada espera. */
  public enum WaitReason {
    /** Sin presupuesto; se reanuda al reintentar con el mismo id. */
    BUDGET_EXHAUSTED,
    /** Cursos no respondió el modo del curso; no se trata como apagado. */
    COURSE_MODE_UNAVAILABLE
  }

  /** Por qué falló una operación. */
  public enum FailureReason {
    /** La salida no cumple el esquema (o no es JSON). */
    SCHEMA_INVALID,
    /** El proveedor cortó la salida. */
    OUTPUT_TRUNCATED,
    /** El proveedor rechazó el pedido. */
    PROVIDER_ERROR
  }
}
