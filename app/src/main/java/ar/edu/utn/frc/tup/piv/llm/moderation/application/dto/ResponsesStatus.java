package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import java.time.Instant;
import java.util.List;

/** Estado de las respuestas guardadas de cada proveedor (MOD-H10b).
 * @param providers uno por proveedor habilitado, en el orden del ruteo */
public record ResponsesStatus(List<ProviderStatus> providers) {

  /** Copia inmutable. */
  public ResponsesStatus {
    providers = List.copyOf(providers);
  }

  /** @param provider id del proveedor
   * @param model modelo configurado
   * @param stored respuestas guardadas de los textos del corpus
   * @param missing llamadas que faltan, en total y por set
   * @param pace ritmo y tiempo estimado
   * @param run si hay una corrida y por qué se detuvo la última */
  public record ProviderStatus(
      String provider, String model, int stored, Missing missing, Pace pace, Run run) {
  }

  /** @param total llamadas que faltan (un texto repetido cuenta una vez)
   * @param calibration las que faltan del set de calibración
   * @param golden las que faltan del golden
   * @param oldest la respuesta guardada más vieja, nula si no hay */
  public record Missing(int total, int calibration, int golden, Instant oldest) {
  }

  /** @param callsPerMinute ritmo configurado, nulo si no hay
   * @param estimatedMinutes tiempo estimado, nulo si no hay ritmo o no falta nada */
  public record Pace(Double callsPerMinute, Double estimatedMinutes) {
  }

  /** @param running si alguna instancia está completando ahora
   * @param stoppedReason RATE_LIMITED, PROVIDER_DOWN, BUDGET_EXHAUSTED o
   *     BREAKER_OPEN, si esta instancia se detuvo */
  public record Run(boolean running, String stoppedReason) {
  }
}
