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
   * Guarda el contenido de las imágenes y los detalles de paso.
   * @param manualId manual dueño
   * @param images contenido de las imágenes
   * @param details detalles de paso
   */
  void saveAll(UUID manualId, List<HelpImageContent> images, List<HelpStepDetail> details);
  /**
   * Busca los detalles de paso de una funcionalidad.
   * @param manualId manual dueño
   * @param featureNumber número de la funcionalidad
   * @return detalles en orden de apartado y paso
   */
  List<HelpStepDetail> findByFeature(UUID manualId, String featureNumber);
  /**
   * Busca el contenido de una imagen del manual activo de quien pide.
   * @param imageId identificador de la imagen
   * @param audience audiencia de quien pide
   * @param organizationId organización de quien pide, o null
   * @return contenido, o vacío si no existe o no le corresponde
   */
  Optional<HelpImageContent> findContent(UUID imageId, HelpAudience audience, UUID organizationId);
  /**
   * Busca solo el hash de una imagen del manual activo de quien pide.
   * @param imageId identificador de la imagen
   * @param audience audiencia de quien pide
   * @param organizationId organización de quien pide, o null
   * @return hash del contenido, o vacío si no existe o no le corresponde
   */
  Optional<String> findSha256(UUID imageId, HelpAudience audience, UUID organizationId);
}
