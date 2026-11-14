package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import java.util.List;
import java.util.UUID;

public record HelpStepImageResponse(
    UUID id, String alt, int width, int height, List<HelpHighlightZoneResponse> zones) {
  /**
   * Maps a domain value.
   * @param image domain value
   * @return response or null
   */
  public static HelpStepImageResponse fromDomain(HelpStepImage image) {
    return image == null ? null : new HelpStepImageResponse(
        image.imageId(), image.altText(), image.width(), image.height(),
        image.zones().stream().map(HelpHighlightZoneResponse::fromDomain).toList());
  }
}
