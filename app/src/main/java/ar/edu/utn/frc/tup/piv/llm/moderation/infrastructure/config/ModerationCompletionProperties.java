package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Ritmo con el que se completan las respuestas de cada proveedor (MOD-H10b),
 * desde llm.moderation.policy.completion.calls-per-minute. Un proveedor sin
 * ritmo se completa sin pausas y no muestra tiempo estimado. */
@Component
@ConfigurationProperties(prefix = "llm.moderation.policy.completion")
public class ModerationCompletionProperties {

  /** Llamadas por minuto, por id de proveedor. */
  private Map<String, Double> callsPerMinute;

  /** Arranca sin ritmos; los completa el binding de Spring. */
  public ModerationCompletionProperties() {
    this.callsPerMinute = new HashMap<>();
  }

  /** No pensado para extensión.
   * @return llamadas por minuto, por id de proveedor */
  public Map<String, Double> getCallsPerMinute() {
    return callsPerMinute;
  }

  /** No pensado para extensión.
   * @param callsPerMinuteParam llamadas por minuto, por id (null: vacío) */
  public void setCallsPerMinute(Map<String, Double> callsPerMinuteParam) {
    this.callsPerMinute = callsPerMinuteParam != null ? callsPerMinuteParam : new HashMap<>();
  }
}
