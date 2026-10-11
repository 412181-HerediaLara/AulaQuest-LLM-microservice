package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Un cambio del corpus rompe una regla de negocio (HTTP 422). El mensaje es
 * fijo: nunca incluye el texto de un mensaje. */
public class CorpusRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Código corto de la regla incumplida. */
  private final String ruleCode;

  /** @param codeParam código corto de la regla incumplida
   * @param message explicación para el ADMIN, sin texto de mensajes */
  public CorpusRuleViolation(String codeParam, String message) {
    super(message);
    this.ruleCode = codeParam;
  }

  /** @return código corto de la regla incumplida */
  public String code() {
    return ruleCode;
  }
}
