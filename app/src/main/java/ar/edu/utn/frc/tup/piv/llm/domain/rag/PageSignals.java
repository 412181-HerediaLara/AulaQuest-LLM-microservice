package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Señales medibles de una página para el clasificador (HU #3989). Solo datos;
 * {@link #NONE} es el valor neutro para fuentes sin análisis de página.
 * @param imageAreaRatio proporción del área cubierta por imágenes, 0..1
 * @param hasTables si la página tiene tablas detectadas por líneas
 * @param hasDiagram si la página tiene un diagrama genuino detectado */
public record PageSignals(double imageAreaRatio, boolean hasTables, boolean hasDiagram) {

  /** Señal neutra: sin imágenes, sin tablas ni diagramas. */
  public static final PageSignals NONE = new PageSignals(0.0, false, false);

  /** Validación defensiva de rango y finitud. */
  public PageSignals {
    if (!Double.isFinite(imageAreaRatio) || imageAreaRatio < 0.0 || imageAreaRatio > 1.0) {
      throw new IllegalArgumentException("imageAreaRatio debe estar entre 0 y 1");
    }
  }
}
