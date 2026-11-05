package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.github;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MarkdownExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** Lee un repositorio de GitHub por la API REST y lo convierte en páginas de
 * texto. No clona el repositorio: resuelve la revisión, recorre el árbol y baja
 * solo los blobs indexables. */
@Component
public final class GitHubRepositoryExtractionAdapter implements RepositoryExtractionPort {

  /** Cliente de la API. */
  private final GitHubApiClient client;

  /** Parser de Markdown. */
  private final MarkdownExtractionPort markdown;

  /** Extractor de PDF y ofimáticos. */
  private final DocumentExtractionPort documents;

  /** Si se indexa código fuente. */
  private final boolean indexSourceCode;

  /** Máximo de caracteres por línea antes de descartar por minificado. */
  private static final int MAX_UNMINIFIED_LINE_LENGTH = 2000;

  /** @param properties configuración del origen
   * @param markdownParam extractor de Markdown
   * @param documentsParam extractor de documentos binarios
   * @param jsonParam mapeador JSON */
  public GitHubRepositoryExtractionAdapter(
      RepositoryProperties properties,
      MarkdownExtractionPort markdownParam,
      DocumentExtractionPort documentsParam,
      ObjectMapper jsonParam) {
    this.client = new GitHubApiClient(properties, jsonParam);
    this.markdown = markdownParam;
    this.documents = documentsParam;
    this.indexSourceCode = properties.indexSourceCode();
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
    JsonNode repo = client.repository(resolved);
    String license = repo.path("license").path("spdx_id").asText(null);
    String commit = client.resolveCommit(resolved);
    JsonNode tree = client.tree(resolved, commit);
    List<RepositoryFile> manifest = new ArrayList<>();
    List<RepositoryFileSelector.Candidate> selected =
        new RepositoryFileSelector(limits, indexSourceCode).select(tree, resolved, manifest);
    List<ExtractedPage> pages = new ArrayList<>();
    long textBytes = 0;
    for (RepositoryFileSelector.Candidate candidate : selected) {
      if (textBytes >= limits.maxTextBytes()) {
        manifest.add(new RepositoryFile(candidate.path(), candidate.blobSha(),
            candidate.mediaType(), candidate.sizeBytes(), "TEXT_LIMIT_EXCEEDED"));
        continue;
      }
      byte[] bytes = client.contents(resolved, commit, candidate.path(), candidate.blobSha());
      if (bytes.length > limits.maxFileBytes()) {
        manifest.add(new RepositoryFile(candidate.path(), candidate.blobSha(),
            candidate.mediaType(), candidate.sizeBytes(), "FILE_TOO_LARGE"));
        continue;
      }
      DecodedFile decoded = decodeFile(candidate, bytes, commit, pages.size());
      if (decoded.errorReason() != null) {
        manifest.add(new RepositoryFile(candidate.path(), candidate.blobSha(),
            candidate.mediaType(), candidate.sizeBytes(), decoded.errorReason()));
        continue;
      }
      List<ExtractedPage> filePages = decoded.pages();
      pages.addAll(filePages);
      for (ExtractedPage page : filePages) {
        textBytes += page.text().getBytes(StandardCharsets.UTF_8).length;
      }
      manifest.add(new RepositoryFile(candidate.path(), candidate.blobSha(),
          candidate.mediaType(), candidate.sizeBytes(), null));
    }
    return new RepositorySnapshot(
        commit, RepositoryUrl.canonical(resolved), license, pages, manifest);
  }

  /** Resultado de decodificar un archivo del repositorio.
   * @param pages páginas extraídas, o {@code null} si falló
   * @param errorReason motivo de exclusión, o {@code null} si fue exitoso */
  private record DecodedFile(List<ExtractedPage> pages, String errorReason) { }

  /** @param candidate archivo seleccionado
   * @param bytes contenido
   * @param commit revisión
   * @param offset páginas ya acumuladas
   * @return el resultado de decodificar el archivo */
  private DecodedFile decodeFile(
      RepositoryFileSelector.Candidate candidate, byte[] bytes, String commit, int offset) {
    try {
      return new DecodedFile(decode(candidate, bytes, commit, offset), null);
    } catch (MaterialRejectionException rejected) {
      String reason = rejected.subReason() != null ? rejected.subReason() : rejected.code();
      return new DecodedFile(null, reason != null ? reason : "UNREADABLE_FILE");
    } catch (IOException | InvalidDocumentSourceException unreadable) {
      // El extractor de producción rechaza un archivo cifrado, de un tipo no
      // permitido o que supera su límite con InvalidDocumentSourceException, no
      // con IOException. En ambos casos se excluye el archivo, no el snapshot.
      return new DecodedFile(null, "UNREADABLE_FILE");
    }
  }

  /** @param candidate archivo seleccionado
   * @param bytes contenido
   * @param commit revisión
   * @param offset páginas ya acumuladas
   * @return las páginas del archivo
   * @throws IOException si un archivo binario no se puede leer */
  private List<ExtractedPage> decode(
      RepositoryFileSelector.Candidate candidate, byte[] bytes, String commit, int offset)
      throws IOException {
    if (SupportedMediaTypes.isMarkdown(candidate.mediaType())) {
      List<ExtractedPage> sections = markdown.extract(
          new String(bytes, StandardCharsets.UTF_8), candidate.path(), commit);
      return renumber(sections, candidate.path(), commit, offset);
    }
    if (SupportedMediaTypes.isText(candidate.mediaType())
        || RepositoryFileSelector.isCode(candidate.mediaType())) {
      String text = new String(bytes, StandardCharsets.UTF_8);
      if (hasMinifiedLine(text, MAX_UNMINIFIED_LINE_LENGTH)) {
        throw new MaterialRejectionException(
            "CODE_FILE_MINIFIED",
            "El archivo contiene lineas superiores a 2000 caracteres sin saltos de linea.");
      }
      return List.of(ExtractedPage.deRepositorio(
          offset + 1, text, candidate.path(), commit));
    }
    return extractBinary(bytes, candidate.path(), commit, offset);
  }

  private static boolean hasMinifiedLine(String text, int maxLineLength) {
    int lineLength = 0;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '\n' || c == '\r') {
        lineLength = 0;
      } else {
        lineLength++;
        if (lineLength > maxLineLength) {
          return true;
        }
      }
    }
    return false;
  }

  /** @param bytes contenido binario
   * @param path ruta del archivo
   * @param commit revisión
   * @param offset páginas ya acumuladas
   * @return las páginas renumeradas
   * @throws IOException si el archivo no se puede leer */
  private List<ExtractedPage> extractBinary(
      byte[] bytes, String path, String commit, int offset) throws IOException {
    ExtractedDocument document = documents.extractTextWithPages(bytes);
    return renumber(document.pages(), path, commit, offset);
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
}
