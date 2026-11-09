package ar.edu.utn.frc.tup.piv.llm.application.exception;

import java.util.Map;

/** El evaluador que ofrecía el aviso ya no se puede calibrar. Es la única falla
 * de la decisión que conserva el cierre EXPIRED del aviso (sin rollback). */
public final class OfferedEvaluatorExpiredException extends CodedException {
  private static final long serialVersionUID = 1L;

  /** @param detail texto para humanos
   * @param params datos variables del mensaje */
  public OfferedEvaluatorExpiredException(String detail, Map<String, Object> params) {
    super(CatalogCodes.LLM_CANDIDATE_NOT_ACTIVATABLE, detail, params);
  }
}
