package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderKeys;
import java.util.Locale;
import java.util.function.Supplier;

/** Marca las llamadas a un proveedor en proceso (ONNX local) para que no
 * consuman el tope diario del gateway: no tienen costo y una cohorte sin IA con
 * mucho material no debe dejar sin embeddings a las que sí usan IA. El uso se
 * sigue registrando en {@link GatewayUsageLog}. */
final class LocalProviderCall {

  /** Marca del hilo actual; anidar llamadas conserva el valor previo. */
  private static final ThreadLocal<Boolean> CURRENT = ThreadLocal.withInitial(() -> false);

  private LocalProviderCall() { }

  /** @return true si la llamada en curso es a un proveedor en proceso */
  static boolean active() {
    return CURRENT.get();
  }

  /** Ejecuta el cuerpo marcándolo como llamada en proceso si corresponde.
   * @param provider proveedor de la llamada
   * @param body ejecución a realizar
   * @param <T> tipo del resultado
   * @return lo que devuelve la ejecución */
  static <T> T with(String provider, Supplier<T> body) {
    if (!isInProcess(provider)) {
      return body.get();
    }
    boolean previous = CURRENT.get();
    CURRENT.set(true);
    try {
      return body.get();
    } finally {
      CURRENT.set(previous);
    }
  }

  // La clave llega del despliegue y no siempre con el case canonical. Más
  // tolerante que ProviderRegistry (que valida antes de normalizar): acá no se
  // rechaza una variante, se la exime igual. Sin esto, "ONNX-LOCAL" consumiría
  // el tope diario de una llamada que no cuesta nada.
  /** @param provider clave del proveedor resuelta por el Gateway
   * @return {@code true} si la llamada corre en proceso */
  private static boolean isInProcess(String provider) {
    return provider != null
        && ProviderKeys.ONNX_LOCAL.equals(provider.strip().toLowerCase(Locale.ROOT));
  }
}
