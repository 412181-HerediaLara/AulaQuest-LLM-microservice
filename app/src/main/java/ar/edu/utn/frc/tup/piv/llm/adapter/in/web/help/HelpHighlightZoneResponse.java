package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpHighlightZone;

/**
 * Zona resaltada de una imagen de paso, en la respuesta HTTP.
 *
 * @param x posición horizontal
 * @param y posición vertical
 * @param width ancho
 * @param height alto
 */
public record HelpHighlightZoneResponse(double x, double y, double width, double height) {
  /**
   * Mapea la zona del dominio.
   * @param zone zona del dominio
   * @return respuesta
   */
  public static HelpHighlightZoneResponse fromDomain(HelpHighlightZone zone) {
    return new HelpHighlightZoneResponse(zone.x(), zone.y(), zone.width(), zone.height());
  }
}
