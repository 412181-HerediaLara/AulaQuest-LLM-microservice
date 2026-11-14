package ar.edu.utn.frc.tup.piv.llm.application.port.out.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpImageContent;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepDetail;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Puerto de salida de las imágenes y los detalles de paso del manual. */
public interface HelpStepImagePort {
  /**
   * Saves image content and step details.
   * @param manualId owning manual
   * @param images image content
   * @param details step details
   */
  void saveAll(UUID manualId, List<HelpImageContent> images, List<HelpStepDetail> details);
  /**
   * Finds details for a feature.
   * @param manualId owning manual
   * @param featureNumber feature identifier
   * @return step details
   */
  List<HelpStepDetail> findByFeature(UUID manualId, String featureNumber);
  /**
   * Finds authorized active content.
   * @param imageId image identifier
   * @param audience requested audience
   * @param organizationId organization or null
   * @return content when available
   */
  Optional<HelpImageContent> findContent(UUID imageId, HelpAudience audience, UUID organizationId);
}
