package ar.edu.utn.frc.tup.piv.llm.application.inference;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** Cuánto espera una operación a que el proveedor responda antes de fallar con
 * PROVIDER_ERROR: desde su aceptación o desde su primer fallo del proveedor.
 * @param window plazo máximo de espera
 * @param clock reloj con el que se compara
 * @param fromFirstFailure si cuenta desde el primer fallo y no la aceptación */
public record ProviderRetryWindow(Duration window, Clock clock, boolean fromFirstFailure) {
  /** Menor que los 30 minutos tras los que Practical pasa a revisión manual. */
  public static final Duration DEFAULT = Duration.ofMinutes(25);

  /** Ventana medida desde la aceptación, como siempre.
   * @param maxWait plazo máximo de espera
   * @param clockParam reloj con el que se compara */
  public ProviderRetryWindow(Duration maxWait, Clock clockParam) {
    this(maxWait, clockParam, false);
  }

  /** Exige plazo y reloj. */
  public ProviderRetryWindow {
    if (window == null || clock == null) {
      throw new IllegalArgumentException("window and clock are required");
    }
  }

  /** @return la ventana por defecto con el reloj del sistema */
  public static ProviderRetryWindow standard() {
    return new ProviderRetryWindow(DEFAULT, Clock.systemUTC());
  }

  /** @param since aceptación de la operación o su primer fallo
   * @return si el plazo ya venció */
  public boolean expired(Instant since) {
    return !Duration.between(since, clock.instant()).minus(window).isNegative();
  }

  /** @return el plazo en minutos enteros, para el texto de la falla */
  public long minutes() {
    return window.toMinutes();
  }
}
