package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Comprueba, <b>sin invocar el nativo</b>, que Tesseract tenga tessdata
 * utilizable: el data-path existe y cada idioma configurado tiene su
 * {@code <lang>.traineddata}. Es la guarda que evita el SIGSEGV de Tesseract
 * (que no es una excepción atrapable) cuando falta el data-path (HU OCR). */
final class TessdataAvailability {

  /** Directorio padre de las versiones de Tesseract en la imagen/paquetes. */
  private static final Path SYSTEM_TESSDATA_PARENT = Path.of("/usr/share/tesseract-ocr");

  /** Directorio tessdata "plano" de algunos paquetes. */
  private static final Path SYSTEM_TESSDATA = Path.of("/usr/share/tessdata");

  private TessdataAvailability() {
    // Utilidad de reglas: no instanciable.
  }

  /** @param dataPath ruta configurada, o vacío
   * @return la ruta efectiva (configurada, {@code TESSDATA_PREFIX} o una de las
   *     estándar), o {@code null} si no hay ninguna */
  static String resolve(String dataPath) {
    return resolve(dataPath, System.getenv("TESSDATA_PREFIX"), standardDataPaths());
  }

  /** Seam para tests: resuelve sin depender del entorno del proceso.
   * @param dataPath ruta configurada, o vacío
   * @param envPrefix valor de {@code TESSDATA_PREFIX}, o vacío
   * @param fallbacks rutas estándar candidatas, en orden
   * @return la ruta efectiva, o {@code null} si ninguna existe */
  static String resolve(String dataPath, String envPrefix, List<String> fallbacks) {
    if (dataPath != null && !dataPath.isBlank()) {
      return dataPath;
    }
    if (envPrefix != null && !envPrefix.isBlank()) {
      return envPrefix;
    }
    for (String candidate : fallbacks) {
      if (candidate != null && !candidate.isBlank() && Files.isDirectory(Path.of(candidate))) {
        return candidate;
      }
    }
    return null;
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
    // Un idioma nulo o vacío es un problema de idioma, no del data-path: sin
    // este
    // chequeo, el split lanzaría una NPE y se reportaría como
    // data_path_missing.
    if (language == null || language.isBlank()) {
      return OcrPort.UNAVAILABLE_LANGUAGE_MISSING;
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
      // Una ruta con caracteres inválidos equivale a "sin data-path": no es un
      // crash.
      return OcrPort.UNAVAILABLE_DATA_PATH_MISSING;
    }
  }

  /** @return las rutas estándar candidatas, en orden, de la imagen del sistema */
  static List<String> standardDataPaths() {
    return standardDataPaths(SYSTEM_TESSDATA_PARENT);
  }

  /** Seam para tests: candidatos a partir de un directorio padre dado.
   * @param versionsParent directorio que contiene las versiones de Tesseract
   * @return las rutas candidatas, con la versión más nueva primero */
  static List<String> standardDataPaths(Path versionsParent) {
    List<String> candidates = new ArrayList<>();
    for (Path versioned : versionedTessdataDirs(versionsParent)) {
      candidates.add(versioned.toString());
    }
    candidates.add(SYSTEM_TESSDATA.toString());
    return candidates;
  }

  /** @param parent directorio que contiene las versiones de Tesseract
   * @return los directorios tessdata versionados existentes, más nuevos primero */
  private static List<Path> versionedTessdataDirs(Path parent) {
    List<Path> dirs = new ArrayList<>();
    File[] versions = parent.toFile().listFiles(File::isDirectory);
    if (versions == null) {
      return dirs;
    }
    for (File version : versions) {
      Path tessdata = version.toPath().resolve("tessdata");
      if (Files.isDirectory(tessdata)) {
        dirs.add(tessdata);
      }
    }
    // La versión más nueva primero: si conviven 4.00 y 5, se elige 5.
    dirs.sort(Comparator.reverseOrder());
    return dirs;
  }
}
