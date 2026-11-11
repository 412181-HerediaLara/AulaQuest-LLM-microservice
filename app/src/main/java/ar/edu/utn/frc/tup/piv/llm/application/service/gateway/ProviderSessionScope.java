package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Supplier;

/** Id de sesión estable de la conversación del tutor que origina la llamada. */
public final class ProviderSessionScope {
  /** Id derivado de la conversación del hilo actual. */
  private static final ThreadLocal<String> ACTIVE = new ThreadLocal<>();

  private ProviderSessionScope() { }

  /** @param <T> resultado
   * @param conversationId conversación del tutor; null corre sin sesión
   * @param body trabajo que llama al modelo
   * @return resultado restaurando el valor previo del hilo */
  public static <T> T with(UUID conversationId, Supplier<T> body) {
    return run(conversationId == null ? null : derive(conversationId), body);
  }

  /** @return id derivado para el proveedor (nunca el id interno), o null sin sesión */
  public static String current() {
    return ACTIVE.get();
  }

  /** @param <T> resultado
   * @param body trabajo del worker
   * @return captura explícita para correr en otro hilo */
  public static <T> Supplier<T> propagate(Supplier<T> body) {
    String captured = ACTIVE.get();
    return () -> run(captured, body);
  }

  private static String derive(UUID conversationId) {
    return UUID.nameUUIDFromBytes(("tutor-conversation:" + conversationId)
        .getBytes(StandardCharsets.UTF_8)).toString();
  }

  private static <T> T run(String sessionId, Supplier<T> body) {
    String previous = ACTIVE.get();
    set(sessionId);
    try {
      return body.get();
    } finally {
      set(previous);
    }
  }

  private static void set(String value) {
    if (value == null) {
      ACTIVE.remove();
    } else {
      ACTIVE.set(value);
    }
  }
}
