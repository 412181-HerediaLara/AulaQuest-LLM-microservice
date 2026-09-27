package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** El adaptador superó el timeout configurado (H10·CA5) — se corta sin colgar
 * el hilo que esperaba la respuesta. */
public class ModelTimeoutException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param message detalle del timeout ocurrido */
  public ModelTimeoutException(String message) {
    super(message);
  }
}
