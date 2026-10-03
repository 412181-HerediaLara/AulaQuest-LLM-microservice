package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.DetectionResult;

/** Puerto de dominio para detectores individuales deterministas. */
// EP-08 H03-08: fuera de todo POST /decisions; se borra en H03-09.
@Deprecated(since = "EP-08")
public interface ModerationDetectorPort {

  /** @return nombre identificador del detector (ej. 'spam' */
  String getName();

  /** Ejecuta la evaluación determinista sobre el texto suministrado.
   * @param text texto a analizar
   * @param courseId identificador de curso para políticas o umbrales
   * @return resultado inmutable de la evaluación */
  DetectionResult detect(String text, String courseId);

  /** Sobrecarga sin contexto de curso.
   * @param text texto a analizar
   * @return resultado inmutable de la evaluación */
  default DetectionResult detect(String text) {
    return detect(text, null);
  }
}
