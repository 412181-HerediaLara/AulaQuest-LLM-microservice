package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** Modelo que la persona eligió para generar en el asistente de rúbricas.
 * La tarea lo abre alrededor de sus llamadas y el modelo del asistente lo lee;
 * la llamada sigue pasando por el AI Gateway. Solo vale en el hilo que lo abre. */
public final class AuthoringModelScope {
  /** Despliegue elegido en este hilo. */
  private static final ThreadLocal<UUID> CHOSEN = new ThreadLocal<>();

  private AuthoringModelScope() {
    // Clase utilitaria.
  }

  /** @param <T> tipo del resultado
   * @param deploymentId despliegue elegido, o {@code null} para el del generador
   * @param body trabajo que invoca al modelo
   * @return lo que devuelve el cuerpo */
  public static <T> T with(UUID deploymentId, Supplier<T> body) {
    UUID previous = CHOSEN.get();
    CHOSEN.set(deploymentId);
    try {
      return body.get();
    } finally {
      if (previous == null) {
        CHOSEN.remove();
      } else {
        CHOSEN.set(previous);
      }
    }
  }

  /** @return el despliegue elegido, o vacío si rige el del generador */
  public static Optional<UUID> current() {
    return Optional.ofNullable(CHOSEN.get());
  }
}
