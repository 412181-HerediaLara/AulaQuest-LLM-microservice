package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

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

  /** @param kindParam tipo de problema
   * @param codeParam código corto de la regla incumplida
   * @param message explicación para el ADMIN, sin texto de mensajes */
  public PolicyRuleViolation(Kind kindParam, String codeParam, String message) {
    super(message);
    this.problem = kindParam;
    this.ruleCode = codeParam;
  }

  /** @return código corto de la regla incumplida */
  public String code() {
    return ruleCode;
  }

  /** @return tipo de problema */
  public Kind kind() {
    return problem;
  }
}
