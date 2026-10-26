package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** Correlación técnica interna, sin determinar identidad contable ni pagador. */
public final class GatewayPhysicalScope {
  /** Operación compartida por candidatos y retries explícitos del Gateway. */
  private static final ThreadLocal<Operation> ROOT_SCOPE = new ThreadLocal<>();
  /** Intento compartido con el worker y sus observaciones tardías. */
  private static final ThreadLocal<GatewayPhysicalAccounting.Session> ATTEMPT_SCOPE = new ThreadLocal<>();

  private GatewayPhysicalScope() { }

  /** Abre una correlación solo cuando el llamador no tiene una.
   * @param <T> resultado
   * @param body operación completa
   * @return resultado */
  public static <T> T operation(Supplier<T> body) {
    if (ROOT_SCOPE.get() != null) {
      return body.get();
    }
    ROOT_SCOPE.set(new Operation(UUID.randomUUID(), new AtomicInteger()));
    try {
      return body.get();
    } finally {
      ROOT_SCOPE.remove();
    }
  }

  /** @return correlación vigente; solo se usa dentro de operation */
  public static Operation currentOperation() {
    return ROOT_SCOPE.get();
  }

  /** Abre una raíz económica explícita sin heredar otro intento.
   * @param <T> resultado
   * @param session capacidad vigente
   * @param body cadena completa
   * @return resultado con restauración del contexto anterior */
  public static <T> T protectedOperation(GatewayLogicalSession session, Supplier<T> body) {
    return with(new Operation(session.id(), new AtomicInteger(), session), null, body);
  }

  /** @return intento físico vigente, nulo en el recorrido legado */
  public static GatewayPhysicalAccounting.Session currentAttempt() {
    return ATTEMPT_SCOPE.get();
  }

  /** Propaga la misma identidad al worker sin herencia implícita.
   * @param <T> resultado
   * @param body trabajo
   * @return trabajo contextualizado */
  public static <T> Supplier<T> propagate(Supplier<T> body) {
    Operation operation = ROOT_SCOPE.get();
    GatewayPhysicalAccounting.Session attempt = ATTEMPT_SCOPE.get();
    return () -> with(operation, attempt, body);
  }

  /** Abre el intento en el llamador y restaura cualquier scope externo.
   * @param <T> resultado
   * @param session intento
   * @param body trabajo
   * @return resultado */
  public static <T> T attempt(GatewayPhysicalAccounting.Session session, Supplier<T> body) {
    return with(ROOT_SCOPE.get(), session, body);
  }

  private static <T> T with(Operation operation, GatewayPhysicalAccounting.Session attempt, Supplier<T> body) {
    Operation previousOperation = ROOT_SCOPE.get();
    GatewayPhysicalAccounting.Session previousAttempt = ATTEMPT_SCOPE.get();
    set(ROOT_SCOPE, operation);
    set(ATTEMPT_SCOPE, attempt);
    try {
      return body.get();
    } finally {
      set(ROOT_SCOPE, previousOperation);
      set(ATTEMPT_SCOPE, previousAttempt);
    }
  }

  private static <T> void set(ThreadLocal<T> local, T value) {
    if (value == null) {
      local.remove();
    } else {
      local.set(value);
    }
  }

  /** @param id correlación estable
   * @param sequence ordinal compartido entre candidatos
   * @param logical capacidad opcional, nunca una política implícita */
  public record Operation(UUID id, AtomicInteger sequence, GatewayLogicalSession logical) {
    /** Raíz física sin cargo.
     * @param idParam correlación
     * @param sequenceParam secuencia compartida */
    public Operation(UUID idParam, AtomicInteger sequenceParam) {
      this(idParam, sequenceParam, null);
    }
  }
}
