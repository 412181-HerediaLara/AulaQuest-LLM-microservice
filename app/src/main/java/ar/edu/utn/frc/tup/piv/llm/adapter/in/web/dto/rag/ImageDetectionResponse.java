package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ImageDetection;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Frontera HTTP en snake_case de una imagen candidata a diagrama detectada en
 * el PDF de un documento. */
public record ImageDetectionResponse(
    @JsonProperty("image_index") int imageIndex,
    @JsonProperty("page_number") int pageNumber,
    Size size,
    String format,
    @JsonProperty("base64_data") String base64Data,
    @JsonProperty("title_hint") String titleHint) {

  /** @param detection imagen detectada de dominio.
   * @return el DTO de frontera equivalente. */
  public static ImageDetectionResponse from(ImageDetection detection) {
    return new ImageDetectionResponse(
        detection.imageIndex(),
        detection.pageNumber(),
        new Size(detection.size().width(), detection.size().height()),
        detection.format(),
        detection.base64Data(),
        detection.titleHint());
  }

  /** Ancho y alto de la imagen en píxeles. */
  public record Size(int width, int height) { }
}
