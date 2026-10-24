package ar.edu.utn.frc.tup.piv.llm.adapter.out.inference;

import java.time.Duration;

/** Cotas de la llamada al modelo del evaluador de prácticos; son
 * configuración, no contrato (se miden en la prueba conjunta).
 * @param providerCap tope de salida que se le pide al proveedor
 * @param maxTimeout tope del tiempo de ejecución contra el proveedor */
public record PracticalInferenceLimits(int providerCap, Duration maxTimeout) {

  /** Exige cotas positivas. */
  public PracticalInferenceLimits {
    if (providerCap < 1 || maxTimeout == null || maxTimeout.isZero() || maxTimeout.isNegative()) {
      throw new IllegalArgumentException("practical inference limits must be positive");
    }
  }

  /** @param requested tope pedido, o {@code null}
   * @return tokens de salida para estimar el costo */
  public int outputTokens(Integer requested) {
    return requested == null ? providerCap : Math.min(requested, providerCap);
  }

  /** @param requestedMs tope pedido en milisegundos, o {@code null}
   * @return tiempo de ejecución a usar */
  public Duration timeout(Long requestedMs) {
    return requestedMs == null ? maxTimeout : Duration.ofMillis(Math.min(requestedMs, maxTimeout.toMillis()));
  }

  /** El tope de salida no se valida: se recorta con {@link #outputTokens}.
   * @param timeoutMs tiempo pedido, o {@code null}
   * @return si el tiempo entra en la política */
  public boolean admitsTimeout(Long timeoutMs) {
    return timeoutMs == null || timeoutMs <= maxTimeout.toMillis();
  }
}
