package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.Map;

/** Un pedido sobre la política rompe una regla (MOD-H10a). El mensaje es fijo:
 * nunca incluye el texto de un mensaje. */
public class PolicyRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Cómo responde la API: 422, 404 o 409. */
  public enum Kind { INVALID, NOT_FOUND, CONFLICT }

  /** Código corto de la regla incumplida. */
  private final String ruleCode;
  /** Tipo de problema. */
  private final Kind problem;
  /** Datos extra para el ADMIN, por ejemplo cuántas respuestas faltan. */
  private final transient Map<String, Object> details;

  /** @param kindParam tipo de problema
   * @param codeParam código corto de la regla incumplida
   * @param message explicación para el ADMIN, sin texto de mensajes */
  public PolicyRuleViolation(Kind kindParam, String codeParam, String message) {
    this(kindParam, codeParam, message, Map.of());
  }

  /** @param kindParam tipo de problema
   * @param codeParam código corto de la regla incumplida
   * @param message explicación para el ADMIN, sin texto de mensajes
   * @param extrasParam datos extra que viajan en el problema */
  public PolicyRuleViolation(
      Kind kindParam, String codeParam, String message, Map<String, Object> extrasParam) {
    super(message);
    this.problem = kindParam;
    this.ruleCode = codeParam;
    this.details = Map.copyOf(extrasParam);
  }

  /** @return código corto de la regla incumplida */
  public String code() {
    return ruleCode;
  }

  /** @return tipo de problema */
  public Kind kind() {
    return problem;
  }

  /** @return datos extra del problema, vacío si no hay */
  public Map<String, Object> extras() {
    return details;
  }
}
