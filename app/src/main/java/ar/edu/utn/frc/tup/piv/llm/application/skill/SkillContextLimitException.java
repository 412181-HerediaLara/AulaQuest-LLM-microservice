package ar.edu.utn.frc.tup.piv.llm.application.skill;

/** Una skill, o el conjunto adjunto, supera los topes de contexto. El mensaje
 * nombra la skill y el tope; el handler lo expone como 422 RFC 7807. */
public final class SkillContextLimitException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param message detalle legible del tope superado */
  public SkillContextLimitException(String message) {
    super(message);
  }
}
