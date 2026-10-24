package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Reglas de estructura y nomenclatura de un repositorio de material teórico.
 * Puras y sin Spring: las usan el preflight de Cursos (por contrato) y la
 * revalidación defensiva de `llm-service` antes de indexar. */
public final class RepositoryStructureRules {

  /** Nombres de carpeta o archivo sin significado que se rechazan. */
  public static final Set<String> FORBIDDEN_NAMES = Set.of(
      "tmp", "temp", "pruebas", "test", "varios", "cosas", "basura", "asdf", "qwerty",
      "pure-con-papas", "sin-titulo", "nuevo", "copia", "final", "final-final", "definitivo",
      "archivo", "doc", "docs2");

  /** Carpetas de servicio que no se validan como unidad. */
  private static final Set<String> SERVICE_DIRECTORIES = Set.of("docs", "assets");

  /** Carpeta canónica de contenido. */
  private static final Pattern DIRECTORY = Pattern.compile("^\\d{2}-[a-z0-9]+(-[a-z0-9]+)*$");

  /** Archivo de contenido: prefijo numérico, kebab-case y extensión admitida. */
  private static final Pattern CONTENT_FILE =
      Pattern.compile("^\\d{2}-[a-z0-9]+(-[a-z0-9]+)*\\.(md|pdf|docx|pptx|xlsx|txt|csv)$");

  /** Asset: kebab-case y extensión de imagen admitida. */
  private static final Pattern ASSET_FILE =
      Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*\\.(png|jpg|jpeg|webp)$");

  /** Nombre de índice permitido en cualquier carpeta. */
  private static final String README = "README.md";

  /** Límites aplicados a la estructura. */
  private final RepositoryLimits limits;

  /** @param limitsParam límites de cantidad, tamaño y profundidad */
  public RepositoryStructureRules(RepositoryLimits limitsParam) {
    this.limits = limitsParam == null ? RepositoryLimits.DEFAULTS : limitsParam;
  }

  /** Valida el manifiesto de un repositorio.
   * @param snapshot repositorio resuelto
   * @param unitSlugs slugs de las unidades reales del curso, o vacío para no validar unidad
   * @param mode modo de validación
   * @return el reporte con todos los problemas detectados */
  public StructureReport validate(
      RepositorySnapshot snapshot, Set<String> unitSlugs, StructureMode mode) {
    List<StructureIssue> issues = new ArrayList<>();
    if (snapshot == null || snapshot.files().isEmpty()) {
      issues.add(new StructureIssue("", "EMPTY_REPOSITORY", "El repositorio no tiene archivos indexables."));
      return new StructureReport(issues);
    }
    Set<String> units = unitSlugs == null ? Set.of() : Set.copyOf(unitSlugs);
    boolean strict = mode != StructureMode.LEGACY;
    for (RepositoryFile file : snapshot.files()) {
      validatePath(file.path(), units, strict, issues);
    }
    return new StructureReport(issues);
  }

  /** @param path ruta relativa a validar
   * @param units slugs de unidades reales
   * @param strict si se exige la convención completa
   * @param issues acumulador de problemas */
  private void validatePath(
      String path, Set<String> units, boolean strict, List<StructureIssue> issues) {
    if (path == null || path.isBlank() || path.startsWith("/") || path.contains("..")
        || path.contains("\\")) {
      issues.add(new StructureIssue(String.valueOf(path), "PATH_UNSAFE",
          "La ruta no puede ser absoluta, contener '..' ni barras invertidas."));
      return;
    }
    String[] segments = path.split("/");
    if (segments.length > limits.maxDepth()) {
      issues.add(new StructureIssue(path, "DEPTH_EXCEEDED",
          "La ruta supera la profundidad máxima de " + limits.maxDepth() + " niveles."));
    }
    for (String segment : segments) {
      if (FORBIDDEN_NAMES.contains(meaningfulName(segment))) {
        issues.add(new StructureIssue(path, "FORBIDDEN_NAME",
            "El nombre '" + segment + "' no está permitido; usá un nombre descriptivo en kebab-case."));
      }
    }
    String fileName = segments[segments.length - 1];
    boolean asset = false;
    for (int i = 0; i < segments.length - 1; i++) {
      String directory = segments[i];
      if ("assets".equals(directory)) {
        asset = true;
      }
      if (strict && !SERVICE_DIRECTORIES.contains(directory)
          && !DIRECTORY.matcher(directory).matches()) {
        issues.add(new StructureIssue(path, "INVALID_DIRECTORY_NAME",
            "La carpeta '" + directory + "' debe tener el formato NN-slug, por ejemplo 02-arquitectura."));
      }
    }
    if (!README.equals(fileName)) {
      Pattern expected = asset ? ASSET_FILE : CONTENT_FILE;
      if (!expected.matcher(fileName).matches()) {
        issues.add(new StructureIssue(path, "INVALID_FILE_NAME",
            "El archivo '" + fileName + "' no cumple la convención "
                + (asset ? "de assets (kebab-case + imagen)." : "NN-slug.md.")));
      }
    }
    if (strict && !units.isEmpty()) {
      String unit = firstContentDirectory(segments);
      if (unit != null && !units.contains(unit)) {
        issues.add(new StructureIssue(path, "UNIT_NOT_FOUND",
            "La carpeta '" + unit + "' no coincide con ninguna unidad del curso."));
      }
    }
  }

  /** @param segments segmentos de la ruta
   * @return la primera carpeta de contenido después de `docs`, o {@code null} */
  private static String firstContentDirectory(String[] segments) {
    if (segments.length <= 1) {
      return null;
    }
    int start = "docs".equals(segments[0]) ? 1 : 0;
    if (start >= segments.length - 1) {
      return null;
    }
    String candidate = segments[start];
    return "assets".equals(candidate) ? null : candidate;
  }

  /** @param segment nombre de archivo o carpeta
   * @return el nombre sin extensión y sin el prefijo numérico, en minúsculas */
  private static String meaningfulName(String segment) {
    String value = segment.toLowerCase(Locale.ROOT);
    int dot = value.lastIndexOf('.');
    if (dot > 0) {
      value = value.substring(0, dot);
    }
    return value.replaceFirst("^\\d{2}-", "");
  }
}
