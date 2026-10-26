package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Firmas binarias ("magic bytes") de los formatos que indexa el RAG. Pura y
 * sin Spring: identifica un archivo por sus primeros bytes, nunca por la
 * extensión ni por el Content-Type declarado. */
final class FileSignatures {
  /** Todo PDF empieza con `%PDF-` (ISO 32000-1 §7.5.2). */
  private static final byte[] PDF = {'%', 'P', 'D', 'F', '-'};
  /** OOXML (DOCX/XLSX/PPTX) y ODF son ZIP: empiezan con `PK\x03\x04`. */
  private static final byte[] ZIP = {0x50, 0x4B, 0x03, 0x04};
  /** Ofimáticos legados (DOC/XLS/PPT) son contenedores OLE2 (CFB). */
  private static final byte[] OLE2 = {
    (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1
  };
  /** RTF empieza con `{\rtf`. */
  private static final byte[] RTF = {'{', '\\', 'r', 't', 'f'};
  /** PNG empieza con `\x89PNG\r\n\x1a\n` (RFC 2083). */
  private static final byte[] PNG = {
    (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
  };
  /** JPEG: marcador SOI seguido de otro marcador, `FF D8 FF`. */
  private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
  /** WEBP es un contenedor RIFF: `RIFF` + 4 bytes de tamaño + `WEBP`. */
  private static final byte[] RIFF = {'R', 'I', 'F', 'F'};
  /** Marca de formato WEBP dentro del contenedor RIFF. */
  private static final byte[] WEBP_MARK = {'W', 'E', 'B', 'P'};
  /** Offset de {@link #WEBP_MARK} dentro del archivo. */
  private static final int WEBP_MARK_OFFSET = 8;

  private FileSignatures() {
  }

  /** @param bytes contenido del archivo
   * @return {@code true} si es un PDF, un ofimático (OOXML/ODF/OLE2) o RTF */
  static boolean isDocument(byte[] bytes) {
    return startsWith(bytes, PDF, 0)
        || startsWith(bytes, ZIP, 0)
        || startsWith(bytes, OLE2, 0)
        || startsWith(bytes, RTF, 0);
  }

  /** @param bytes contenido del archivo
   * @param mediaType tipo MIME del contrato, en minúsculas
   * @return {@code true} si los bytes tienen la firma de ese tipo */
  static boolean matches(byte[] bytes, String mediaType) {
    return switch (mediaType == null ? "" : mediaType) {
      case SupportedMediaTypes.PDF -> startsWith(bytes, PDF, 0);
      case SupportedMediaTypes.DOCX, SupportedMediaTypes.XLSX, SupportedMediaTypes.PPTX ->
          startsWith(bytes, ZIP, 0);
      case SupportedMediaTypes.DOC, SupportedMediaTypes.XLS, SupportedMediaTypes.PPT ->
          startsWith(bytes, OLE2, 0);
      case SupportedMediaTypes.PNG -> startsWith(bytes, PNG, 0);
      case SupportedMediaTypes.JPEG -> startsWith(bytes, JPEG, 0);
      case SupportedMediaTypes.WEBP ->
          startsWith(bytes, RIFF, 0) && startsWith(bytes, WEBP_MARK, WEBP_MARK_OFFSET);
      default -> false;
    };
  }

  private static boolean startsWith(byte[] bytes, byte[] magic, int offset) {
    if (bytes == null || bytes.length < offset + magic.length) {
      return false;
    }
    for (int i = 0; i < magic.length; i++) {
      if (bytes[offset + i] != magic[i]) {
        return false;
      }
    }
    return true;
  }
}
