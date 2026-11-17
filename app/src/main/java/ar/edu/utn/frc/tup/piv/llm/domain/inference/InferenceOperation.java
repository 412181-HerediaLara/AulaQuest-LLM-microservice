package ar.edu.utn.frc.tup.piv.llm.domain.inference;

import java.math.BigDecimal;
import java.time.Instant;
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
  private static final Detail EMPTY = new Detail(null, null, null, List.of(), null);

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

  /** @param reason motivo de política por el que espera
   * @param holdUntil hasta cuándo la retiene la política; pasado ese momento falla
   * @return la operación en espera retenida por la política */
  public InferenceOperation waiting(WaitReason reason, Instant holdUntil) {
    var held = new Detail(reason, null, null, List.of(), null, null, holdUntil);
    return next(InferenceStatus.WAITING, held, cost);
  }

  /** @return la operación que venció su retención de política, sin gasto */
  public InferenceOperation holdExpired() {
    var failure = new Detail(null, FailureReason.AI_UNAVAILABLE_MANUAL, null, List.of());
    return failed(failure, InferenceCost.NONE);
  }

  /** @return la operación despachada; se guarda antes de enviarla */
  public InferenceOperation dispatched() {
    return next(InferenceStatus.DISPATCHED, EMPTY, cost);
  }

  /** @param output salida original del modelo
   * @param charged gasto confirmado
   * @return la operación completada */
  public InferenceOperation completed(String output, InferenceCost charged) {
    return completed(output, charged, null);
  }

  /** @param output salida original del modelo
   * @param charged gasto confirmado
   * @param run modelo, uso y fin de la generación
   * @return la operación completada */
  public InferenceOperation completed(String output, InferenceCost charged, ModelRun run) {
    return next(InferenceStatus.COMPLETED, new Detail(null, null, output, List.of(), run), charged);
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

  /** @param messages mensajes ya armados por el llamador (system y user)
   * @param outputSchema esquema JSON de la salida (subconjunto propio)
   * @param maxOutputTokens tope de salida pedido, o {@code null}
   * @param timeoutMs tope de la ejecución contra el proveedor, o {@code null}
   * @param estimatedUsd costo estimado, para reservar presupuesto
   * @param externalReference referencia opaca del llamador, o {@code null} */
  public record Payload(List<Message> messages, String outputSchema, Integer maxOutputTokens,
      Long timeoutMs, BigDecimal estimatedUsd, String externalReference) {

    /** Exige mensajes, esquema y un costo estimado no negativo. */
    public Payload {
      if (messages == null || messages.isEmpty() || outputSchema == null || outputSchema.isBlank()
          || estimatedUsd == null || estimatedUsd.signum() < 0) {
        throw new IllegalArgumentException("messages, output schema and a non-negative estimate are required");
      }
      messages = List.copyOf(messages);
    }

    /** Atajo con un system y un user, sin cotas ni referencia.
     * @param instructions mensaje system
     * @param input mensaje user
     * @param schemaParam esquema de salida
     * @param usdParam costo estimado */
    public Payload(String instructions, String input, String schemaParam, BigDecimal usdParam) {
      this(List.of(new Message("system", instructions), new Message("user", input)), schemaParam, null, null,
          usdParam, null);
    }
  }

  /** @param role system o user
   * @param content texto ya armado; nunca se registra en logs */
  public record Message(String role, String content) { }

  // Motivo de espera o de fallo, salida original y errores. Usa `//` y no
  // Javadoc: Checkstyle exige @param por componente y PMD CommentSize topa el
  // Javadoc en 6 líneas.
  //  - waitReason: por qué espera, o null.
  //  - failureReason: por qué falló, o null.
  //  - output: salida original del modelo, sin reparar, o null.
  //  - violations: errores de validación por ruta.
  //  - run: modelo, uso y fin de la generación, o null.
  //  - failureDetail: qué falló, sin secretos ni contenido, o null.
  //  - aiHoldUntil: hasta cuándo la retiene la política, o null; solo con WAITING.
  public record Detail(WaitReason waitReason, FailureReason failureReason, String output,
      List<SchemaViolation> violations, ModelRun run, String failureDetail, Instant aiHoldUntil) {
    /** Tope de la columna {@code failure_detail}. */
    private static final int MAX_FAILURE_DETAIL = 500;

    /** @param waitParam por qué espera
     * @param failureParam por qué falló
     * @param outputParam salida original
     * @param violationsParam errores por ruta
     * @param runParam modelo, uso y fin de la generación
     * @param failureDetailParam qué falló, o {@code null} */
    public Detail(WaitReason waitParam, FailureReason failureParam, String outputParam,
        List<SchemaViolation> violationsParam, ModelRun runParam, String failureDetailParam) {
      this(waitParam, failureParam, outputParam, violationsParam, runParam, failureDetailParam, null);
    }

    /** Sin detalle propio del fallo: rige el texto fijo del motivo.
     * @param waitParam por qué espera
     * @param failureParam por qué falló
     * @param outputParam salida original
     * @param violationsParam errores por ruta
     * @param runParam modelo, uso y fin de la generación */
    public Detail(WaitReason waitParam, FailureReason failureParam, String outputParam,
        List<SchemaViolation> violationsParam, ModelRun runParam) {
      this(waitParam, failureParam, outputParam, violationsParam, runParam, null);
    }

    /** Sin datos de la llamada.
     * @param waitParam por qué espera
     * @param failureParam por qué falló
     * @param outputParam salida original
     * @param violationsParam errores por ruta */
    public Detail(WaitReason waitParam, FailureReason failureParam, String outputParam,
        List<SchemaViolation> violationsParam) {
      this(waitParam, failureParam, outputParam, violationsParam, null);
    }

    /** Copia inmutable de los errores. */
    public Detail {
      violations = List.copyOf(Objects.requireNonNullElse(violations, List.of()));
      if (failureDetail != null && failureDetail.length() > MAX_FAILURE_DETAIL) {
        failureDetail = failureDetail.substring(0, MAX_FAILURE_DETAIL);
      }
    }

    /** @return el detalle propio del fallo o, sin él, el texto fijo del motivo;
     * {@code null} si no hay fallo */
    public String failureMessage() {
      if (failureReason == null) {
        return null;
      }
      return failureDetail != null ? failureDetail : failureReason.detail();
    }
  }

  /** Por qué una operación aceptada espera. */
  public enum WaitReason {
    /** Sin presupuesto; se reanuda al reintentar con el mismo id. */
    BUDGET_EXHAUSTED,
    /** Cursos no respondió el modo del curso; no se trata como apagado. */
    COURSE_MODE_UNAVAILABLE,
    /** El curso no tiene un modelo usable para el evaluador. */
    MODEL_UNAVAILABLE,
    /** La política retiene el trabajo: la key del docente no sirve ahora. */
    TEACHER_KEY_UNAVAILABLE,
    /** La política apagó la función; espera por si vuelve a la organización. */
    FUNCTION_OFF,
    /** La función exige la key de un docente y el curso no tiene una activa. */
    FUNCTION_REQUIRES_TEACHER_KEY
  }

  /** Por qué falló una operación. */
  public enum FailureReason {
    /** La salida no cumple el esquema (o no es JSON). */
    SCHEMA_INVALID,
    /** El proveedor cortó la salida. */
    OUTPUT_TRUNCATED,
    /** El proveedor rechazó el pedido. */
    PROVIDER_ERROR,
    /** The request does not fit the assigned deployment (provider HTTP 413,
     * context-length code, or the pre-call {@code max_request_tokens} guard).
     * Terminal: resending the same bytes to the same deployment fails again. */
    REQUEST_TOO_LARGE,
    /** El modelo no está disponible. */
    MODEL_UNAVAILABLE,
    /** Falla interna sin salida utilizable. */
    INTERNAL_ERROR,
    /** Venció la retención de política sin que la función volviera a servir. */
    AI_UNAVAILABLE_MANUAL,
    /** Ninguna key puede corregir ahora (la del docente falló y no hay
     * respaldo, o la política corta). */
    AI_UNAVAILABLE,
    /** Se agotó el presupuesto del corrector al ejecutar; no se espera. */
    BUDGET_EXHAUSTED;

    /** @return detalle sin secretos, prompts ni contenido de alumnos */
    public String detail() {
      return switch (this) {
        case SCHEMA_INVALID -> "La salida no cumple el esquema acordado.";
        case OUTPUT_TRUNCATED -> "La salida se cortó por el límite de tokens.";
        case PROVIDER_ERROR -> "El proveedor rechazó el pedido.";
        case REQUEST_TOO_LARGE -> "El pedido supera el tamaño que admite el modelo asignado.";
        case MODEL_UNAVAILABLE -> "El modelo no está disponible.";
        case INTERNAL_ERROR -> "Falla interna sin salida utilizable.";
        case AI_UNAVAILABLE_MANUAL -> "La IA no estuvo disponible en el plazo de espera; requiere revisión manual.";
        case AI_UNAVAILABLE -> "Ninguna key pudo corregir ahora.";
        case BUDGET_EXHAUSTED -> "Se agotó el presupuesto del corrector de prácticos.";
      };
    }
  }
}
