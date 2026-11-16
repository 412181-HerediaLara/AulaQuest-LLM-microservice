package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.domain.policy.RoutingReason;
import java.util.Optional;
import java.util.function.Supplier;

/** Por dónde sale la llamada de IA que se está haciendo en este hilo (key del
 * docente, de la organización o respaldo). Quien enruta lo abre alrededor de
 * la llamada y {@link GatewayUsageLog} lo lee al registrarla. Fuera de un
 * alcance no se sabe y la fila queda sin motivo. */
public final class RoutingReasonScope {
  /** Motivo vigente en este hilo. */
  private static final ThreadLocal<RoutingReason> ACTIVE = new ThreadLocal<>();

  private RoutingReasonScope() {
    // Clase utilitaria.
  }

  /** @param <T> tipo del resultado
   * @param reason por dónde sale la llamada del cuerpo
   * @param body trabajo que invoca al modelo
   * @return lo que devuelve el cuerpo */
  public static <T> T with(RoutingReason reason, Supplier<T> body) {
    RoutingReason previous = ACTIVE.get();
    ACTIVE.set(reason);
    try {
      return body.get();
    } finally {
      if (previous == null) {
        ACTIVE.remove();
      } else {
        ACTIVE.set(previous);
      }
    }
  }

  /** @return el motivo vigente en este hilo, si hay uno */
  public static Optional<RoutingReason> current() {
    return Optional.ofNullable(ACTIVE.get());
  }
}
