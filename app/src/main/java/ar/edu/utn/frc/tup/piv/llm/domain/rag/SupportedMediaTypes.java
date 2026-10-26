package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Locale;
import java.util.Set;

/** Tipos MIME que admite el contrato de ingesta de material con Tema 02
 * (v1.7.0, enum de {@code media_type}). Es la única lista: la usan el
 * consumidor, el validador, el worker y el extractor, para que no diverjan.
 * Pura y sin Spring. Las comparaciones no distinguen mayúsculas. */
public final class SupportedMediaTypes {

  /** PDF. */
  public static final String PDF = "application/pdf";

  /** Word legado (OLE2). */
  public static final String DOC = "application/msword";

  /** Word OOXML. */
  public static final String DOCX =
      "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

  /** Excel legado (OLE2). */
  public static final String XLS = "application/vnd.ms-excel";

  /** Excel OOXML. */
  public static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

  /** PowerPoint legado (OLE2). */
  public static final String PPT = "application/vnd.ms-powerpoint";

  /** PowerPoint OOXML. */
  public static final String PPTX =
      "application/vnd.openxmlformats-officedocument.presentationml.presentation";

  /** CSV: texto sin firma binaria. */
  public static final String CSV = "text/csv";

  /** Texto plano: sin firma binaria. */
  public static final String TXT = "text/plain";

  /** Markdown: texto sin firma binaria, con estructura de encabezados. */
  public static final String MARKDOWN = "text/markdown";

  /** HTML: texto sin firma binaria, con secciones por encabezados. */
  public static final String HTML = "text/html";

  /** PNG. */
  public static final String PNG = "image/png";

  /** JPEG. */
  public static final String JPEG = "image/jpeg";

  /** WEBP. */
  public static final String WEBP = "image/webp";

  /** Documentos ofimáticos (se extraen con Tika y tienen firma OLE2 o ZIP). */
  public static final Set<String> OFFICE = Set.of(DOC, DOCX, XLS, XLSX, PPT, PPTX);

  /** Texto sin firma binaria: su integridad la da el SHA-256 declarado. */
  public static final Set<String> TEXT = Set.of(CSV, TXT, MARKDOWN, HTML);

  /** Imágenes: se indexan por OCR. */
  public static final Set<String> IMAGES = Set.of(PNG, JPEG, WEBP);

  /** Los tipos admitidos: los 14 del contrato v1.7.0 (Markdown y HTML incluidos). */
  public static final Set<String> ALL =
      Set.of(PDF, DOC, DOCX, XLS, XLSX, PPT, PPTX, CSV, TXT, MARKDOWN, HTML, PNG, JPEG, WEBP);

  private SupportedMediaTypes() {
  }

  /** @param mediaType tipo declarado, en cualquier combinación de mayúsculas
   * @return el tipo en minúsculas, o {@code null} si viene {@code null} */
  public static String canonical(String mediaType) {
    return mediaType == null ? null : mediaType.trim().toLowerCase(Locale.ROOT);
  }

  /** @param mediaType tipo declarado
   * @return {@code true} si el contrato lo admite */
  public static boolean isSupported(String mediaType) {
    return mediaType != null && ALL.contains(canonical(mediaType));
  }

  /** @param mediaType tipo declarado
   * @return {@code true} si es PDF */
  public static boolean isPdf(String mediaType) {
    return PDF.equals(canonical(mediaType));
  }

  /** Los pasos que leen un PDF con PDFBox (diagramas, tablas, OCR de páginas)
   * no aplican a otro formato. Sin tipo declarado (job anterior al contrato),
   * los bytes se tratan como antes.
   * @param mediaType tipo declarado, o {@code null}
   * @param bytes binario del material, o {@code null}
   * @return los bytes si son de un PDF o sin tipo declarado; si no, {@code null} */
  public static byte[] pdfOnly(String mediaType, byte[] bytes) {
    return mediaType == null || isPdf(mediaType) ? bytes : null;
  }

  /** @param mediaType tipo declarado
   * @return {@code true} si es CSV, texto plano, Markdown o HTML */
  public static boolean isText(String mediaType) {
    return mediaType != null && TEXT.contains(canonical(mediaType));
  }

  /** @param mediaType tipo declarado
   * @return {@code true} si es una imagen admitida (PNG, JPEG o WEBP) */
  public static boolean isImage(String mediaType) {
    return mediaType != null && IMAGES.contains(canonical(mediaType));
  }

  /** @param mediaType tipo declarado
   * @return {@code true} si es Markdown editable */
  public static boolean isMarkdown(String mediaType) {
    return MARKDOWN.equals(canonical(mediaType));
  }

  /** @param mediaType tipo declarado
   * @return {@code true} si es un archivo HTML */
  public static boolean isHtml(String mediaType) {
    return HTML.equals(canonical(mediaType));
  }
}
