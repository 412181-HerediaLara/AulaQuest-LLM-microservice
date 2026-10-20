package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import java.util.function.Supplier;

/** Pagador explícito compartido, separado de cada raíz física hija. */
public final class ProviderCostScope {
  /** No hay herencia automática entre hilos. */
  private static final ThreadLocal<ProviderCostSession> CAPABILITY_SCOPE = new ThreadLocal<>();

  private ProviderCostScope() { }

  /** @return sesión económica de la solicitud, o null */
  public static ProviderCostSession current() {
    return CAPABILITY_SCOPE.get();
  }

  /** @param <T> resultado
   * @param session sesión autorizada
   * @param body trabajo
   * @return resultado con restauración */
  public static <T> T with(ProviderCostSession session, Supplier<T> body) {
    var before = CAPABILITY_SCOPE.get();
    set(session);
    try {
      return body.get();
    } finally {
      set(before);
    }
  }

  /** @param <T> resultado
   * @param body worker
   * @return worker con sesión capturada explícitamente */
  public static <T> Supplier<T> propagate(Supplier<T> body) {
    var captured = current();
    return () -> with(captured, body);
  }

  private static void set(ProviderCostSession session) {
    if (session == null) {
      CAPABILITY_SCOPE.remove();
    } else {
      CAPABILITY_SCOPE.set(session);
    }
  }
}
