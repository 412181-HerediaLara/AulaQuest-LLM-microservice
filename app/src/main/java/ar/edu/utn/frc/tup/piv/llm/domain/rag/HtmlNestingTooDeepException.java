package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** El HTML supera la profundidad de anidado que el extractor recorre sin
 * riesgo de desbordar la pila. Es un rechazo permanente del material: reintentar
 * no lo corrige. */
public class HtmlNestingTooDeepException extends InvalidDocumentSourceException {
  private static final long serialVersionUID = 1L;

  /** @param maxDepth profundidad máxima admitida */
  public HtmlNestingTooDeepException(int maxDepth) {
    super("El HTML supera la profundidad máxima de anidado (" + maxDepth + " niveles)");
  }
}
