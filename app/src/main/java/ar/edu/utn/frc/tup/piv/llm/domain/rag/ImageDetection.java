package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** @param imageIndex índice de la imagen dentro del PDF
 * @param pageNumber página donde aparece la imagen
 * @param size ancho y alto de la imagen en píxeles
 * @param format formato de la imagen (p.ej. "png", "jpeg")
 * @param base64Data contenido de la imagen codificado en base64
 * @param titleHint texto cercano a la imagen que sugiere un título/caption */
public record ImageDetection(
    int imageIndex,
    int pageNumber,
    Size size,
    String format,
    String base64Data,
    String titleHint) {

  /** @param width ancho de la imagen en píxeles
   * @param height alto de la imagen en píxeles */
  public record Size(int width, int height) { }
}
