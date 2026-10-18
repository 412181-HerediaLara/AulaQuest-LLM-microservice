package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import java.nio.file.Files;
import java.nio.file.Path;

/** Comprueba, <b>sin invocar el nativo</b>, que Tesseract tenga tessdata
 * utilizable: el data-path existe y cada idioma configurado tiene su
 * {@code <lang>.traineddata}. Es la guarda que evita el SIGSEGV de Tesseract
 * (que no es una excepción atrapable) cuando falta el data-path (HU OCR). */
final class TessdataAvailability {

  private TessdataAvailability() {
    // Utilidad de reglas: no instanciable.
  }

  /** @param dataPath ruta configurada, o vacío para caer a {@code TESSDATA_PREFIX}
   * @return la ruta efectiva, o {@code null} si no hay ninguna */
  static String resolve(String dataPath) {
    if (dataPath != null && !dataPath.isBlank()) {
      return dataPath;
    }
    return System.getenv("TESSDATA_PREFIX");
  }

  /** @param dataPath ruta configurada, o vacío
   * @param language idiomas separados por {@code +}
   * @return {@code true} si el nativo se puede invocar sin arriesgar un crash */
  static boolean available(String dataPath, String language) {
    return reason(dataPath, language) == null;
  }

  /** @param dataPath ruta configurada, o vacío
   * @param language idiomas separados por {@code +}
   * @return el motivo cerrado de indisponibilidad, o {@code null} si está listo */
  static String reason(String dataPath, String language) {
    String path = resolve(dataPath);
    if (path == null || path.isBlank()) {
      return OcrPort.UNAVAILABLE_DATA_PATH_MISSING;
    }
    try {
      Path dir = Path.of(path);
      if (!Files.isDirectory(dir)) {
        return OcrPort.UNAVAILABLE_DATA_PATH_MISSING;
      }
      for (String lang : language.split("\\+")) {
        String trimmed = lang.trim();
        if (!trimmed.isEmpty() && !Files.isRegularFile(dir.resolve(trimmed + ".traineddata"))) {
          return OcrPort.UNAVAILABLE_LANGUAGE_MISSING;
        }
      }
      return null;
    } catch (RuntimeException malformedPath) {
      // Una ruta con caracteres inválidos equivale a "sin data-path": no es un crash.
      return OcrPort.UNAVAILABLE_DATA_PATH_MISSING;
    }
  }
}
