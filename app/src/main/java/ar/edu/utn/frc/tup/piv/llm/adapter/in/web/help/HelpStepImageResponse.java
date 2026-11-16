package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import java.util.List;
import java.util.UUID;

// Imagen de un paso, en la respuesta HTTP: id para pedir el contenido,
// texto alternativo, tamaño en píxeles y zonas a resaltar.
public record HelpStepImageResponse(
    UUID id, String alt, int width, int height, List<HelpHighlightZoneResponse> zones) {
  /**
   * Mapea la imagen del dominio.
   * @param image imagen del dominio, o null
   * @return respuesta, o null si no hay imagen
   */
  public static HelpStepImageResponse fromDomain(HelpStepImage image) {
    return image == null ? null : new HelpStepImageResponse(
        image.imageId(), image.altText(), image.width(), image.height(),
        image.zones().stream().map(HelpHighlightZoneResponse::fromDomain).toList());
  }
}
