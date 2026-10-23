package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import java.util.function.Supplier;

/** Llamada que sale con la key personal de un docente (decisión del 2026-10-21).
 * La paga el docente: queda registrada, pero no cuenta para los topes de la
 * plataforma ni descuenta del presupuesto del curso o del saldo del alumno. */
public final class PersonalKeyCall {
  /** Si este hilo despacha una llamada con key personal. */
  private static final ThreadLocal<Boolean> IN_CALL = new ThreadLocal<>();

  private PersonalKeyCall() {
    // Clase utilitaria.
  }

  /** @param <T> resultado
   * @param body despacho de la llamada
   * @return lo que devuelve el despacho */
  public static <T> T with(Supplier<T> body) {
    Boolean previous = IN_CALL.get();
    IN_CALL.set(Boolean.TRUE);
    try {
      return ProviderCostScope.with(null, body);
    } finally {
      if (previous == null) {
        IN_CALL.remove();
      } else {
        IN_CALL.set(previous);
      }
    }
  }

  /** @return si este hilo despacha una llamada con key personal */
  public static boolean active() {
    return Boolean.TRUE.equals(IN_CALL.get());
  }
}
