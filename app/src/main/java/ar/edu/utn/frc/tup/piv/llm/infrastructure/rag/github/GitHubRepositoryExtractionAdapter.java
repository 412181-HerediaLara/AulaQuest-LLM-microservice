package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.github;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MarkdownExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryFile;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryRef;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositorySnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryUrl;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportedMediaTypes;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Lee un repositorio de GitHub por la API REST y lo convierte en páginas de
 * texto. No clona el repositorio: resuelve la revisión, recorre el árbol y baja
 * solo los blobs indexables. */
@Component
public class GitHubRepositoryExtractionAdapter implements RepositoryExtractionPort {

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

  /** Extensiones de imagen que se registran pero no se indexan en el MVP. */
  private static final Set<String> IMAGES = Set.of("png", "jpg", "jpeg", "webp");

  /** Directorios que nunca se recorren. */
  private static final Set<String> EXCLUDED_DIRECTORIES = Set.of(
      ".git", "node_modules", "dist", "build", "target", "vendor");

  /** Cantidad de caracteres de un SHA-1 de Git. */
  private static final int GIT_SHA_LENGTH = 40;

  /** Cliente HTTP sin estado compartido. */
  private final HttpClient http;

  /** Configuración del origen. */
  private final RepositoryProperties properties;

  /** Parser de Markdown. */
  private final MarkdownExtractionPort markdown;

  /** Extractor de PDF y ofimáticos. */
  private final DocumentExtractionPort documents;

  /** JSON de la API. */
  private final ObjectMapper json;

  /** @param propertiesParam configuración del origen
   * @param markdownParam extractor de Markdown
   * @param documentsParam extractor de documentos binarios
   * @param jsonParam mapeador JSON */
  public GitHubRepositoryExtractionAdapter(
      RepositoryProperties propertiesParam,
      MarkdownExtractionPort markdownParam,
      DocumentExtractionPort documentsParam,
      ObjectMapper jsonParam) {
    this.properties = propertiesParam;
    this.markdown = markdownParam;
    this.documents = documentsParam;
    this.json = jsonParam;
    this.http = HttpClient.newBuilder()
        .connectTimeout(propertiesParam.effectiveTimeout())
        .build();
  }

  @Override
  public RepositorySnapshot extract(
      String url, String ref, String path, RepositoryLimits limits) {
    RepositoryRef parsed = RepositoryUrl.parse(url);
    RepositoryRef resolved = new RepositoryRef(
        parsed.owner(),
        parsed.repo(),
        ref == null || ref.isBlank() ? parsed.ref() : ref,
        path == null || path.isBlank() ? parsed.path() : path);
    JsonNode repo = get("/repos/" + resolved.owner() + "/" + resolved.repo());
    String license = repo.path("license").path("spdx_id").asText(null);
    String commit = resolveCommit(resolved);
    JsonNode tree = get(
        "/repos/" + resolved.owner() + "/" + resolved.repo() + "/git/trees/" + commit
            + "?recursive=1");
    if (tree.path("truncated").asBoolean(false)) {
      throw new RepositoryExtractionException(resolved.owner() + "/" + resolved.repo(), 422);
    }
    List<RepositoryFile> manifest = new ArrayList<>();
    List<Candidate> selected = select(tree, resolved, limits, manifest);
    List<ExtractedPage> pages = new ArrayList<>();
    long textBytes = 0;
    for (Candidate candidate : selected) {
      if (textBytes >= limits.maxTextBytes()) {
        manifest.add(candidate.file("TEXT_LIMIT_EXCEEDED"));
        continue;
      }
      byte[] bytes = download(resolved, commit, candidate.path());
      int before = pages.size();
      if (SupportedMediaTypes.isMarkdown(candidate.mediaType())) {
        List<ExtractedPage> sections =
            markdown.extract(new String(bytes, StandardCharsets.UTF_8), candidate.path(), commit);
        pages.addAll(renumber(sections, candidate.path(), commit, pages.size()));
      } else if (SupportedMediaTypes.isText(candidate.mediaType())) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        pages.add(ExtractedPage.deRepositorio(
            pages.size() + 1, text, candidate.path(), commit));
      } else {
        pages.addAll(extractBinary(bytes, candidate.path(), commit, pages.size()));
      }
      for (int i = before; i < pages.size(); i++) {
        textBytes += pages.get(i).text().length();
      }
      manifest.add(candidate.file(null));
    }
    return new RepositorySnapshot(
        commit, RepositoryUrl.canonical(resolved), license, pages, manifest);
  }

  /** @param tree árbol recursivo de Git
   * @param ref referencia pedida
   * @param limits límites
   * @param manifest manifiesto donde registrar los excluidos
   * @return los archivos seleccionados para indexar */
  private List<Candidate> select(
      JsonNode tree, RepositoryRef ref, RepositoryLimits limits, List<RepositoryFile> manifest) {
    List<Candidate> selected = new ArrayList<>();
    for (JsonNode node : tree.path("tree")) {
      if (!"blob".equals(node.path("type").asText())) {
        continue;
      }
      String path = node.path("path").asText();
      String reason = exclusionReason(path, ref, limits);
      if (reason != null) {
        manifest.add(new RepositoryFile(path, node.path("sha").asText(), mediaType(path),
            node.path("size").asLong(0), reason));
        continue;
      }
      if (selected.size() >= limits.maxFiles()) {
        manifest.add(new RepositoryFile(path, node.path("sha").asText(), mediaType(path),
            node.path("size").asLong(0), "FILE_LIMIT_EXCEEDED"));
        continue;
      }
      selected.add(new Candidate(
          path, node.path("sha").asText(), mediaType(path), node.path("size").asLong(0)));
    }
    return selected;
  }

  /** @param path ruta relativa
   * @param ref referencia pedida
   * @param limits límites
   * @return el motivo de exclusión, o {@code null} si se indexa */
  private static String exclusionReason(String path, RepositoryRef ref, RepositoryLimits limits) {
    if (path.startsWith("/") || path.contains("..") || path.contains("\\")) {
      return "PATH_UNSAFE";
    }
    String[] segments = path.split("/");
    if (segments.length > limits.maxDepth()) {
      return "DEPTH_EXCEEDED";
    }
    for (String segment : segments) {
      if (EXCLUDED_DIRECTORIES.contains(segment.toLowerCase(Locale.ROOT))) {
        return "EXCLUDED_DIRECTORY";
      }
    }
    if (ref.hasPath() && !path.startsWith(ref.path() + "/")) {
      return "OUTSIDE_PATH";
    }
    String extension = extension(path);
    if (IMAGES.contains(extension)) {
      return "IMAGE_NOT_INDEXED";
    }
    if (!MEDIA_TYPES.containsKey(extension)) {
      return "UNSUPPORTED_FILE";
    }
    return null;
  }

  /** @param path ruta del archivo
   * @return el tipo MIME decidido por extensión, o {@code application/octet-stream} */
  private static String mediaType(String path) {
    return MEDIA_TYPES.getOrDefault(extension(path), "application/octet-stream");
  }

  /** @param path ruta del archivo
   * @return la extensión en minúsculas, o cadena vacía */
  private static String extension(String path) {
    int dot = path.lastIndexOf('.');
    return dot < 0 ? "" : path.substring(dot + 1).toLowerCase(Locale.ROOT);
  }

  /** @param ref referencia pedida
   * @return el commit SHA resuelto */
  private String resolveCommit(RepositoryRef ref) {
    if (ref.ref().matches("[0-9a-fA-F]{" + GIT_SHA_LENGTH + "}")) {
      return ref.ref().toLowerCase(Locale.ROOT);
    }
    JsonNode commit = get("/repos/" + ref.owner() + "/" + ref.repo() + "/commits/" + ref.ref());
    return commit.path("sha").asText();
  }

  /** @param ref referencia
   * @param commit revisión resuelta
   * @param path ruta del archivo
   * @return el contenido decodificado */
  private byte[] download(RepositoryRef ref, String commit, String path) {
    String encoded = encodePath(path);
    JsonNode content = get(
        "/repos/" + ref.owner() + "/" + ref.repo() + "/contents/" + encoded + "?ref=" + commit);
    String payload = content.path("content").asText("");
    try {
      return Base64.getMimeDecoder().decode(payload);
    } catch (IllegalArgumentException invalid) {
      throw new RepositoryExtractionException(ref.owner() + "/" + ref.repo(), 422, invalid);
    }
  }

  /** @param bytes contenido binario
   * @param path ruta del archivo
   * @param commit revisión
   * @param offset páginas ya acumuladas
   * @return las páginas renumeradas */
  private List<ExtractedPage> extractBinary(
      byte[] bytes, String path, String commit, int offset) {
    try {
      ExtractedDocument document = documents.extractTextWithPages(bytes);
      return renumber(document.pages(), path, commit, offset);
    } catch (IOException unreadable) {
      throw new RepositoryExtractionException(path, 422, unreadable);
    }
  }

  /** @param pages páginas de un archivo
   * @param path ruta del archivo
   * @param commit revisión
   * @param offset páginas ya acumuladas
   * @return las páginas con numeración global y metadata de origen */
  private static List<ExtractedPage> renumber(
      List<ExtractedPage> pages, String path, String commit, int offset) {
    List<ExtractedPage> result = new ArrayList<>(pages.size());
    for (int i = 0; i < pages.size(); i++) {
      ExtractedPage page = pages.get(i);
      result.add(new ExtractedPage(
          offset + i + 1, page.text(), page.signals(), path, commit));
    }
    return result;
  }

  /** @param path ruta a codificar por segmentos
   * @return la ruta con cada segmento URL-encoded */
  private static String encodePath(String path) {
    StringBuilder encoded = new StringBuilder();
    for (String segment : path.split("/")) {
      if (!encoded.isEmpty()) {
        encoded.append('/');
      }
      encoded.append(URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20"));
    }
    return encoded.toString();
  }

  /** @param path ruta relativa a la API
   * @return el JSON de la respuesta
   * @throws RepositoryExtractionException si el status no es 2xx */
  private JsonNode get(String path) {
    URI uri = URI.create(properties.normalizedBaseUrl() + path);
    HttpRequest.Builder request = HttpRequest.newBuilder(uri)
        .timeout(properties.effectiveTimeout())
        .header("Accept", "application/vnd.github+json")
        .header("User-Agent", "llm-service-rag")
        .GET();
    if (properties.hasToken()) {
      request.header("Authorization", "Bearer " + properties.token());
    }
    try {
      HttpResponse<String> response =
          http.send(request.build(), HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() < 200 || response.statusCode() >= 300) {
        throw new RepositoryExtractionException(uri.getPath(), response.statusCode());
      }
      return json.readTree(response.body());
    } catch (IOException failure) {
      throw new RepositoryExtractionException(uri.getPath(), 0, failure);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new RepositoryExtractionException(uri.getPath(), 0, interrupted);
    }
  }

  /** @param path ruta del archivo
   * @param blobSha SHA del blob
   * @param mediaType tipo MIME decidido
   * @param sizeBytes tamaño declarado
   * @param exclusionReason motivo de exclusión, o {@code null} */
  private record Candidate(
      String path, String blobSha, String mediaType, long sizeBytes, String exclusionReason) {

    /** @param path ruta del archivo
     * @param blobShaParam SHA del blob
     * @param mediaTypeParam tipo MIME
     * @param sizeBytesParam tamaño declarado
     * @param exclusionReasonParam motivo de exclusión */
    Candidate(String path, String blobShaParam, String mediaTypeParam, long sizeBytesParam) {
      this(path, blobShaParam, mediaTypeParam, sizeBytesParam, null);
    }

    /** @param reason motivo de exclusión
     * @return el manifiesto del archivo */
    RepositoryFile file(String reason) {
      return new RepositoryFile(path, blobSha, mediaType, sizeBytes, reason);
    }
  }
}
