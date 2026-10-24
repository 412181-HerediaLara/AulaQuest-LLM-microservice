package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.github;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryFile;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryRef;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportedMediaTypes;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Decide qué archivos del árbol se indexan y cuáles se excluyen. La
 * selección es determinista: primero el README de la raíz, después
 * {@code docs/**} y por último el resto por ruta lexicográfica. */
final class RepositoryFileSelector {

  /** Extensiones indexables y su tipo MIME. */
  private static final Map<String, String> MEDIA_TYPES = Map.of(
      "md", SupportedMediaTypes.MARKDOWN,
      "markdown", SupportedMediaTypes.MARKDOWN,
      "pdf", SupportedMediaTypes.PDF,
      "docx", SupportedMediaTypes.DOCX,
      "pptx", SupportedMediaTypes.PPTX,
      "xlsx", SupportedMediaTypes.XLSX,
      "txt", SupportedMediaTypes.TXT,
      "csv", SupportedMediaTypes.CSV);

  /** Extensiones de código fuente, solo si el origen lo habilita. */
  private static final Map<String, String> CODE_MEDIA_TYPES = Map.of(
      "java", "text/x-java-source",
      "kt", "text/x-kotlin",
      "ts", "text/typescript",
      "js", "text/javascript",
      "py", "text/x-python",
      "sql", "application/sql",
      "yml", "application/yaml",
      "yaml", "application/yaml");

  /** Extensiones de imagen que se registran pero no se indexan en el MVP. */
  private static final Set<String> IMAGES = Set.of("png", "jpg", "jpeg", "webp");

  /** Directorios que nunca se recorren. */
  private static final Set<String> ALWAYS_EXCLUDED_DIRECTORIES = Set.of(
      ".git", "node_modules", "dist", "build", "target", "vendor");

  /** Directorios de tests de código: se excluyen solo bajo {@code src/}. */
  private static final Set<String> CODE_TEST_DIRECTORIES = Set.of(
      "test", "tests", "__tests__", "spec");

  /** Nombre del índice raíz. */
  private static final String README = "README.md";

  /** Archivos de bloqueo de dependencias, sin valor para el material. */
  private static final Set<String> EXCLUDED_FILES = Set.of(
      "package-lock.json", "yarn.lock", "pnpm-lock.yaml", "poetry.lock",
      "pipfile.lock", "go.sum", "cargo.lock");

  /** Orden de prioridad de la selección. */
  private static final Comparator<Candidate> ORDER = Comparator
      .comparingInt((Candidate candidate) -> priority(candidate.path()))
      .thenComparing(Candidate::path);

  /** Límites de la extracción. */
  private final RepositoryLimits limits;

  /** Si se indexa código fuente. */
  private final boolean indexSourceCode;

  /** @param limitsParam límites de la extracción
   * @param indexSourceCodeParam {@code true} para indexar código fuente */
  RepositoryFileSelector(RepositoryLimits limitsParam, boolean indexSourceCodeParam) {
    this.limits = limitsParam;
    this.indexSourceCode = indexSourceCodeParam;
  }

  /** @param tree árbol recursivo de Git
   * @param ref referencia pedida
   * @param manifest manifiesto donde registrar los excluidos
   * @return los archivos seleccionados para indexar, en orden determinista */
  List<Candidate> select(JsonNode tree, RepositoryRef ref, List<RepositoryFile> manifest) {
    List<Candidate> eligible = new ArrayList<>();
    for (JsonNode node : tree.path("tree")) {
      if (!"blob".equals(node.path("type").asText())) {
        continue;
      }
      String path = node.path("path").asText();
      long size = node.path("size").asLong(0);
      String reason = exclusionReason(path, ref, size);
      if (reason != null) {
        manifest.add(file(node, path, reason));
        continue;
      }
      eligible.add(new Candidate(path, node.path("sha").asText(), mediaType(path), size));
    }
    eligible.sort(ORDER);
    List<Candidate> selected = new ArrayList<>();
    for (Candidate candidate : eligible) {
      if (selected.size() >= limits.maxFiles()) {
        manifest.add(new RepositoryFile(candidate.path(), candidate.blobSha(),
            candidate.mediaType(), candidate.sizeBytes(), "FILE_LIMIT_EXCEEDED"));
        continue;
      }
      selected.add(candidate);
    }
    return selected;
  }

  /** @param path ruta del archivo
   * @return la prioridad de selección */
  private static int priority(String path) {
    if (README.equals(path)) {
      return 0;
    }
    return path.startsWith("docs/") ? 1 : 2;
  }

  /** @param node nodo del árbol
   * @param path ruta del archivo
   * @param reason motivo de exclusión
   * @return el manifiesto del archivo */
  private RepositoryFile file(JsonNode node, String path, String reason) {
    return new RepositoryFile(path, node.path("sha").asText(), mediaType(path),
        node.path("size").asLong(0), reason);
  }

  /** @param path ruta relativa
   * @param ref referencia pedida
   * @param size tamaño declarado
   * @return el motivo de exclusión, o {@code null} si se indexa */
  private String exclusionReason(String path, RepositoryRef ref, long size) {
    String pathReason = pathReason(path, ref);
    if (pathReason != null) {
      return pathReason;
    }
    String fileReason = fileReason(path);
    if (fileReason != null) {
      return fileReason;
    }
    return size > limits.maxFileBytes() ? "FILE_TOO_LARGE" : null;
  }

  /** @param path ruta relativa
   * @param ref referencia pedida
   * @return el motivo de exclusión por ruta, o {@code null} */
  private String pathReason(String path, RepositoryRef ref) {
    if (path.startsWith("/") || path.contains("..") || path.contains("\\")) {
      return "PATH_UNSAFE";
    }
    String[] segments = path.split("/");
    if (segments.length > limits.maxDepth()) {
      return "DEPTH_EXCEEDED";
    }
    boolean underSrc = path.toLowerCase(Locale.ROOT).startsWith("src/");
    for (String segment : segments) {
      String lower = segment.toLowerCase(Locale.ROOT);
      if (ALWAYS_EXCLUDED_DIRECTORIES.contains(lower)
          || (underSrc && CODE_TEST_DIRECTORIES.contains(lower))) {
        return "EXCLUDED_DIRECTORY";
      }
    }
    // El path pedido puede ser un subdirectorio o, con un enlace `blob/`, el
    // archivo mismo.
    if (ref.hasPath() && !path.equals(ref.path()) && !path.startsWith(ref.path() + "/")) {
      return "OUTSIDE_PATH";
    }
    return null;
  }

  /** @param path ruta relativa
   * @return el motivo de exclusión por nombre o tipo, o {@code null} */
  private String fileReason(String path) {
    String[] segments = path.split("/");
    String fileName = segments[segments.length - 1].toLowerCase(Locale.ROOT);
    if (EXCLUDED_FILES.contains(fileName) || fileName.contains(".min.")) {
      return "EXCLUDED_FILE";
    }
    String extension = extension(path);
    if (IMAGES.contains(extension)) {
      return "IMAGE_NOT_INDEXED";
    }
    return isIndexable(extension) ? null : "UNSUPPORTED_FILE";
  }

  /** @param extension extensión en minúsculas
   * @return {@code true} si la extensión se indexa con la configuración actual */
  private boolean isIndexable(String extension) {
    return MEDIA_TYPES.containsKey(extension)
        || (indexSourceCode && CODE_MEDIA_TYPES.containsKey(extension));
  }

  /** @param mediaType tipo MIME decidido por extensión
   * @return {@code true} si es código fuente indexado como texto */
  static boolean isCode(String mediaType) {
    return CODE_MEDIA_TYPES.containsValue(mediaType);
  }

  /** @param path ruta del archivo
   * @return el tipo MIME decidido por extensión */
  private String mediaType(String path) {
    String extension = extension(path);
    String known = MEDIA_TYPES.get(extension);
    if (known != null) {
      return known;
    }
    String code = CODE_MEDIA_TYPES.get(extension);
    return code != null ? code : "application/octet-stream";
  }

  /** @param path ruta del archivo
   * @return la extensión en minúsculas, o cadena vacía */
  private static String extension(String path) {
    int dot = path.lastIndexOf('.');
    return dot < 0 ? "" : path.substring(dot + 1).toLowerCase(Locale.ROOT);
  }

  /** Archivo seleccionado para descargar.
   * @param path ruta del archivo
   * @param blobSha SHA del blob
   * @param mediaType tipo MIME
   * @param sizeBytes tamaño declarado */
  record Candidate(String path, String blobSha, String mediaType, long sizeBytes) { }
}
