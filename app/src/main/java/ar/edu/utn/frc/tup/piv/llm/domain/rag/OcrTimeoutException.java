package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** El OCR de una imagen del material no terminó dentro de su presupuesto. Es
 * saturación del worker, no un fallo del material: el trabajo se reintenta en
 * vez de reportarse como imagen sin texto. */
public class OcrTimeoutException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param message detalle del timeout, sin datos del material */
  public OcrTimeoutException(String message) {
    super(message);
  }
}
