package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import java.util.Map;

/** Ritmo de las llamadas a cada proveedor al completar respuestas (MOD-H10b).
 * @param callsPerMinute llamadas por minuto, por id de proveedor; sin entrada
 *     no hay pausa ni tiempo estimado */
public record CompletionRates(Map<String, Double> callsPerMinute) {

  /** Copia inmutable. */
  public CompletionRates {
    callsPerMinute = Map.copyOf(callsPerMinute);
  }
}
