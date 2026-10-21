package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * El proveedor no pudo responder una pregunta después de los reintentos del
 * AI Gateway. Es una falla de esa llamada, no del pedido: el generador marca
 * la pregunta como fallida y sigue con las demás. Extiende
 * {@link IllegalStateException} para que quien ya la trataba así (la
 * regeneración de una pregunta) responda igual que antes.
 */
public final class QuestionModelFailureException extends IllegalStateException {

  private static final long serialVersionUID = 1L;

  /**
   * @param message detalle técnico de la falla
   * @param cause falla original del AI Gateway
   */
  public QuestionModelFailureException(String message, Throwable cause) {
    super(message, cause);
  }
}
