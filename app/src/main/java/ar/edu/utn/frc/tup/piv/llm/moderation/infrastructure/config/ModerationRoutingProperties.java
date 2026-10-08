package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Ruteo entre proveedores de moderación desde llm.moderation.routing.*
 * (H05-05): modo, orden de prioridad y timeout propio por proveedor. Sin
 * configuración: prioridad safeguard → omni y el timeout general. */
@Component
@ConfigurationProperties(prefix = "llm.moderation.routing")
public class ModerationRoutingProperties {

  /** Orden por defecto: el safeguard decide y omni es el respaldo. */
  static final List<String> DEFAULT_ORDER = List.of("llama-guard", "omni-moderation");

  /** Modo de ruteo. */
  private ModerationRoutingMode mode;
  /** Ids de proveedor en orden de prioridad; el resto va al final. */
  private List<String> order;
  /** Timeout por id de proveedor, en ms; el que falta usa el general. */
  private Map<String, Long> callTimeoutMs;

  /** Arranca con los valores por defecto; los pisa el binding de Spring. */
  public ModerationRoutingProperties() {
    this.mode = ModerationRoutingMode.PRIORITY;
    this.order = DEFAULT_ORDER;
    this.callTimeoutMs = new HashMap<>();
  }

  /** No pensado para extensión.
   * @return modo de ruteo */
  public ModerationRoutingMode getMode() {
    return mode;
  }

  /** No pensado para extensión.
   * @param modeParam modo de ruteo (null: PRIORITY) */
  public void setMode(ModerationRoutingMode modeParam) {
    this.mode = modeParam != null ? modeParam : ModerationRoutingMode.PRIORITY;
  }

  /** No pensado para extensión.
   * @return ids de proveedor en orden de prioridad */
  public List<String> getOrder() {
    return order;
  }

  /** No pensado para extensión.
   * @param orderParam ids en orden de prioridad (null: el orden por defecto) */
  public void setOrder(List<String> orderParam) {
    this.order = orderParam != null ? List.copyOf(orderParam) : DEFAULT_ORDER;
  }

  /** No pensado para extensión.
   * @return timeout en ms por id de proveedor */
  public Map<String, Long> getCallTimeoutMs() {
    return callTimeoutMs;
  }

  /** No pensado para extensión.
   * @param callTimeoutMsParam timeout en ms por id de proveedor (null: vacío) */
  public void setCallTimeoutMs(Map<String, Long> callTimeoutMsParam) {
    this.callTimeoutMs = callTimeoutMsParam != null ? callTimeoutMsParam : new HashMap<>();
  }
}
