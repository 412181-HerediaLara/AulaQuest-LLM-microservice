package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentUploadValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlDocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlNestingTooDeepException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MarkdownExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportedMediaTypes;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Resuelve la extracción de un material FILE: descarga, valida tipo,
 * tamaño, SHA-256 y firma, y elige el extractor del MIME declarado. Sin
 * {@code media_type}, la ruta relativa va por el Gateway de Cursos y la URL
 * prefirmada absoluta por la descarga prefirmada, sin token M2M (LLM-006). */
final class FileMaterialExtractor {

  /** Tipo por extensión, para trabajos legados sin {@code media_type}. */
  private static final Map<String, String> TYPE_BY_EXTENSION = Map.ofEntries(
      Map.entry("pdf", SupportedMediaTypes.PDF),
      Map.entry("doc", SupportedMediaTypes.DOC),
      Map.entry("docx", SupportedMediaTypes.DOCX),
      Map.entry("xls", SupportedMediaTypes.XLS),
      Map.entry("xlsx", SupportedMediaTypes.XLSX),
      Map.entry("ppt", SupportedMediaTypes.PPT),
      Map.entry("pptx", SupportedMediaTypes.PPTX),
      Map.entry("csv", SupportedMediaTypes.CSV),
      Map.entry("txt", SupportedMediaTypes.TXT),
      Map.entry("md", SupportedMediaTypes.MARKDOWN),
      Map.entry("markdown", SupportedMediaTypes.MARKDOWN),
      Map.entry("html", SupportedMediaTypes.HTML),
      Map.entry("htm", SupportedMediaTypes.HTML),
      Map.entry("png", SupportedMediaTypes.PNG),
      Map.entry("jpg", SupportedMediaTypes.JPEG),
      Map.entry("jpeg", SupportedMediaTypes.JPEG),
      Map.entry("webp", SupportedMediaTypes.WEBP));

  /** Descarga el material por referencia. */
  private final MaterialFetcher materials;

  /** Descarga documentos legacy por el Gateway de Cursos. */
  private final CourseContentPort courseContent;
  /** Persisted course owners. */
  private final CourseOrganizationQueryPort courseOwners;

  /** Extrae documentos ofimáticos y texto. */
  private final DocumentExtractionPort documents;

  /** Extrae secciones Markdown. */
  private final MarkdownExtractionPort markdown;

  /** Extrae secciones HTML. */
  private final HtmlDocumentExtractionPort html;

  /** Enriquece PDFs con señales de diagramas. */
  private final DiagramSignalEnricher diagrams;

  /** OCR de imágenes publicadas como material. */
  private final ImageTextExtractor imageText;

  /** Valida tamaño, tipo y firma. */
  private final DocumentUploadValidator validator;

  /** @param sources extractores configurados para FILE
   * @param courseContentParam descarga legacy por el Gateway
   * @param courseOwnersParam dueños persistidos de cursos
   * @param materialsParam descarga por referencia
   * @param maxUploadBytes tope de bytes del archivo
   * @param imageOcrBudget presupuesto máximo del OCR */
  FileMaterialExtractor(
      RagIngestionJobWorker.Extractors.Documents sources,
      CourseContentPort courseContentParam,
      CourseOrganizationQueryPort courseOwnersParam,
      MaterialFetcher materialsParam,
      long maxUploadBytes,
      Duration imageOcrBudget) {
    this.materials = materialsParam;
    this.courseContent = courseContentParam;
    this.courseOwners = courseOwnersParam;
    this.documents = sources.extraction();
    this.markdown = sources.markdown();
    this.html = sources.html();
    this.diagrams = new DiagramSignalEnricher(sources.diagramDetector());
    this.imageText = new ImageTextExtractor(sources.ocr(), imageOcrBudget);
    this.validator = new DocumentUploadValidator(maxUploadBytes);
  }

  /** @param job trabajo FILE
   * @return las páginas extraídas y el binario descargado */
  Extraction extract(RagIngestionJob job) {
    if (job.source().mediaType() == null) {
      return isAbsoluteUrl(job.url()) ? extractLegacyPresigned(job) : extractLegacy(job);
    }
    String mediaType = job.source().mediaType();
    // Rechazo temprano por metadatos declarados, antes de descargar (T19).
    validator.validateMediaType(mediaType);
    validator.validateDeclaredMaterialSize(job.source().sizeBytes());
    if (SupportedMediaTypes.isImage(mediaType)) {
      imageText.ensureAvailable();
    }
    DownloadedObject downloaded = materials.fetch(job);
    // Antes de extraer: con la huella distinta no se indexa nada.
    validator.validateContentHash(job.source().contentHash(), downloaded.sha256());
    validator.validateDocumentSignature(downloaded.bytes(), mediaType);
    return extractByType(job, downloaded, mediaType);
  }

  /** Trabajo legado sin {@code media_type} con URL prefirmada: el tipo sale
   * de la extensión del objeto y se valida como uno declarado (LLM-006).
   * @param job trabajo FILE legado
   * @return las páginas extraídas y el binario descargado */
  private Extraction extractLegacyPresigned(RagIngestionJob job) {
    String mediaType = typeFromExtension(job);
    if (mediaType == null) {
      throw new MaterialRejectionException(
          MaterialIndexingFailureReason.UNSUPPORTED_MEDIA_TYPE.name(),
          "No se pudo determinar el tipo del material legado por la extensión del objeto");
    }
    if (SupportedMediaTypes.isImage(mediaType)) {
      imageText.ensureAvailable();
    }
    DownloadedObject downloaded = materials.fetch(job);
    if (job.source().contentHash() != null) {
      validator.validateContentHash(job.source().contentHash(), downloaded.sha256());
    }
    validator.validateDocumentSignature(downloaded.bytes(), mediaType);
    return extractByType(job, downloaded, mediaType);
  }

  /** @param job trabajo cuyo binario ya se descargó y validó
   * @param downloaded binario descargado
   * @param mediaType tipo ya validado contra el contrato
   * @return las páginas extraídas y el binario */
  private Extraction extractByType(RagIngestionJob job, DownloadedObject downloaded, String mediaType) {
    if (SupportedMediaTypes.isMarkdown(mediaType)) {
      List<ExtractedPage> pages =
          markdown.extract(new String(downloaded.bytes(), StandardCharsets.UTF_8), null, null);
      if (pages.isEmpty() || pages.stream().allMatch(p -> p.text().isBlank())) {
        throw new MaterialRejectionException(
            "SECTION_EMPTY_OR_DRAFT",
            "La sección editorial está vacía o en borrador.");
      }
      return new Extraction(pages, downloaded.bytes());
    }
    if (SupportedMediaTypes.isHtml(mediaType)) {
      return extractHtml(downloaded.bytes());
    }
    if (SupportedMediaTypes.isImage(mediaType)) {
      return new Extraction(imageText.extract(job, downloaded.bytes()), downloaded.bytes());
    }
    return extractDocument(downloaded.bytes(), mediaType);
  }

  private Extraction extractHtml(byte[] bytes) {
    if (html == null) {
      throw new MaterialRejectionException(
          MaterialIndexingFailureReason.INVALID_FILE.name(),
          "No hay extractor HTML configurado");
    }
    List<ExtractedPage> pages;
    try {
      pages = html.extract(bytes);
    } catch (HtmlNestingTooDeepException tooDeep) {
      MaterialRejectionException rejection = new MaterialRejectionException(
          RagIngestionJobWorker.QUALITY_CHECK_FAILED, tooDeep.getMessage());
      rejection.initCause(tooDeep);
      throw rejection;
    }
    if (pages.isEmpty()) {
      throw new MaterialRejectionException(
          RagIngestionJobWorker.QUALITY_CHECK_FAILED, "El HTML no tiene texto indexable");
    }
    return new Extraction(pages, bytes);
  }

  private Extraction extractDocument(byte[] bytes, String mediaType) {
    if (SupportedMediaTypes.isPdf(mediaType)) {
      return extractPdf(bytes);
    }
    validator.validateDetectedOfficeType(mediaType, documents.detectMediaType(bytes));
    try {
      return new Extraction(documents.extractTextWithPages(bytes).pages(), bytes);
    } catch (IOException readFailure) {
      throw new UncheckedIOException(readFailure);
    }
  }

  /** @param url URL del trabajo
   * @return {@code true} si es una URL absoluta HTTP(S) (prefirmada) */
  private static boolean isAbsoluteUrl(String url) {
    if (url == null) {
      return false;
    }
    String lower = url.trim().toLowerCase(Locale.ROOT);
    return lower.startsWith("https://") || lower.startsWith("http://");
  }

  /** @param job trabajo legado
   * @return el tipo según la extensión de la key, del nombre o de la URL,
   *     o {@code null} si no se puede determinar */
  private static String typeFromExtension(RagIngestionJob job) {
    for (String name : new String[] {job.source().objectRef(), job.source().fileName(), urlPath(job.url())}) {
      String type = name == null ? null : TYPE_BY_EXTENSION.get(extension(name));
      if (type != null) {
        return type;
      }
    }
    return null;
  }

  /** @param url URL absoluta
   * @return su ruta, sin query, o {@code null} si no se puede parsear */
  private static String urlPath(String url) {
    try {
      return URI.create(url.trim()).getPath();
    } catch (IllegalArgumentException notUri) {
      return null;
    }
  }

  /** @param name nombre o ruta
   * @return la extensión en minúsculas, sin el punto, o vacío */
  private static String extension(String name) {
    int dot = name.lastIndexOf('.');
    return dot < 0 || dot < name.lastIndexOf('/')
        ? ""
        : name.substring(dot + 1).toLowerCase(Locale.ROOT);
  }

  private Extraction extractLegacy(RagIngestionJob job) {
    byte[] bytes = courseContent.downloadDocument(courseOwners.find(job.courseCohortId())
        .orElseThrow(OrganizationScopeUnavailableException::new), job.url(), job.traceparent(), job.requestId());
    validator.validateContent(bytes, job.contentId());
    return extractPdf(bytes);
  }

  private Extraction extractPdf(byte[] bytes) {
    try {
      List<ExtractedPage> pages = documents.extractTextWithPages(bytes).pages();
      return new Extraction(diagrams.enrich(pages, bytes), bytes);
    } catch (IOException readFailure) {
      throw new UncheckedIOException(readFailure);
    }
  }
}
