package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpImageContent;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImageNotFoundException;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lectura del contenido de las imágenes de paso del manual activo. */
@Service
@Transactional(readOnly = true)
public class HelpStepImageQueryService {

  /** Puerto de imágenes de paso. */
  private final HelpStepImagePort images;

  /** @param imagesParam puerto de imágenes de paso */
  public HelpStepImageQueryService(HelpStepImagePort imagesParam) {
    this.images = imagesParam;
  }

  /**
   * Devuelve el contenido de una imagen si es del manual activo de quien pide.
   * @param imageId identificador de la imagen
   * @param audience audiencia resuelta de quien pide
   * @param organizationId organización de quien pide
   * @return contenido de la imagen
   * @throws HelpStepImageNotFoundException si no existe o no le corresponde
   */
  public HelpImageContent content(UUID imageId, HelpAudience audience, UUID organizationId) {
    return images.findContent(imageId, audience, organizationId)
        .orElseThrow(() -> new HelpStepImageNotFoundException(imageId));
  }

  /**
   * Devuelve el hash de una imagen sin leer sus bytes, para validar la caché.
   * @param imageId identificador de la imagen
   * @param audience audiencia resuelta de quien pide
   * @param organizationId organización de quien pide
   * @return hash del contenido
   * @throws HelpStepImageNotFoundException si no existe o no le corresponde
   */
  public String sha256(UUID imageId, HelpAudience audience, UUID organizationId) {
    return images.findSha256(imageId, audience, organizationId)
        .orElseThrow(() -> new HelpStepImageNotFoundException(imageId));
  }
}
