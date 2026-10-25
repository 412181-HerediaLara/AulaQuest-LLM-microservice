package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Validación de una fuente antes de indexarla (#669, HU 4477). Pura y sin
 * Spring. No valida por extensión ni Content-Type: valida por firma binaria
 * (PDF, ofimáticos OOXML/ODF, OLE2 legado, RTF). El texto plano, CSV, Markdown
 * y HTML se excluyen: no tienen firma. La comprobación de MIME la hace Apache
 * Tika. */
public final class DocumentUploadValidator {
  /** Factor de conversión de bytes a megabytes usado en los mensajes. */
  private static final double BYTES_PER_MEGABYTE = 1024.0 * 1024.0;

  /** Tipo MIME de PDF; la lista del contrato está en {@link SupportedMediaTypes}. */
  public static final String PDF_MEDIA_TYPE = SupportedMediaTypes.PDF;

  /** Máximo de {@code size_bytes} del contrato de ingesta (20 MB). */
  public static final long MATERIAL_CONTRACT_MAX_BYTES = 20_971_520L;

  /** Código canónico del contrato para un tipo no soportado (T19). */
  private static final String UNSUPPORTED_MEDIA_TYPE = "UNSUPPORTED_MEDIA_TYPE";

  /** Código canónico del contrato para un tamaño excedido (T19). */
  private static final String SIZE_LIMIT_EXCEEDED = "SIZE_LIMIT_EXCEEDED";

  /** Código canónico del contrato para un archivo inválido (T19). */
  private static final String INVALID_FILE = "INVALID_FILE";

  /** Código canónico del contrato para una huella que no coincide (#7606). */
  private static final String HASH_MISMATCH = "HASH_MISMATCH";

  /** Tamaño máximo, en bytes, aceptado para una fuente subida. */
  private final long maxUploadBytes;

  /** @param maxUploadBytesParam tamaño máximo, en bytes */
  public DocumentUploadValidator(long maxUploadBytesParam) {
    this.maxUploadBytes = maxUploadBytesParam;
  }

  /** Compara la huella de lo descargado con la que declaró Cursos (#7606).
   * Si difieren, el objeto cambió o se corrompió después de publicarse: no se
   * indexa y el fallo es permanente.
   * @param declared SHA-256 hexadecimal de {@code contentHash.value}
   * @param downloaded SHA-256 hexadecimal de los bytes descargados
   * @throws MaterialRejectionException con {@code HASH_MISMATCH} */
  public void validateContentHash(String declared, String downloaded) {
    if (declared == null || !declared.equalsIgnoreCase(downloaded)) {
      throw new MaterialRejectionException(
          HASH_MISMATCH, "El SHA-256 del material descargado no coincide con el declarado");
    }
  }

  /** Valida el tamaño declarado antes de leer el archivo entero en memoria.
   * @param sizeInBytes tamaño declarado del archivo, en bytes
   * @param fileName nombre del archivo, usado en el mensaje de error
   * @throws InvalidDocumentSourceException si el tamaño es cero o supera el tope */
  public void validateDeclaredSize(long sizeInBytes, String fileName) {
    if (sizeInBytes <= 0) {
      throw new InvalidDocumentSourceException(
          describe(fileName) + " está vacío: no tiene contenido para indexar.");
    }
    if (sizeInBytes > maxUploadBytes) {
      throw new InvalidDocumentSourceException(
          describe(fileName)
              + " pesa "
              + megabytes(sizeInBytes)
              + " MB y supera el máximo permitido de "
              + megabytes(maxUploadBytes)
              + " MB.");
    }
  }

  /** Valida el contenido ya cargado: tamaño real y firma binaria de archivo.
   * @param bytes contenido del archivo ya leído en memoria
   * @param fileName nombre del archivo, usado en el mensaje de error
   * @throws InvalidDocumentSourceException si el tamaño o la firma son inválidos */
  public void validateContent(byte[] bytes, String fileName) {
    validateDeclaredSize(bytes == null ? 0 : bytes.length, fileName);
    if (!FileSignatures.isDocument(bytes)) {
      throw new InvalidDocumentSourceException(
          describe(fileName)
              + " no es un documento válido: su contenido no es PDF ni un archivo ofimático"
              + " soportado (Word, Excel, PowerPoint, OpenDocument o RTF). Verificá que el archivo"
              + " no esté corrupto.");
    }
  }

  /** Rechazo temprano por tipo declarado, antes de descargar (HU #3964 / T19).
   * Admite los tipos del contrato v1.7.0 ({@link SupportedMediaTypes}).
   * @param mediaType tipo declarado por Cursos
   * @throws MaterialRejectionException con {@code UNSUPPORTED_MEDIA_TYPE} */
  public void validateMediaType(String mediaType) {
    if (!SupportedMediaTypes.isSupported(mediaType)) {
      throw new MaterialRejectionException(
          UNSUPPORTED_MEDIA_TYPE, "El tipo declarado del material no está soportado: " + mediaType);
    }
  }

  /** Rechazo temprano por tamaño declarado, antes de descargar (T19). Usa el
   * mismo tope que la descarga ({@code llm.rag.max-upload-bytes}), una sola fuente.
   * @param sizeBytes tamaño declarado por Cursos, en bytes
   * @throws MaterialRejectionException con {@code SIZE_LIMIT_EXCEEDED} */
  public void validateDeclaredMaterialSize(Long sizeBytes) {
    if (sizeBytes == null || sizeBytes < 1 || sizeBytes > maxUploadBytes) {
      throw new MaterialRejectionException(
          SIZE_LIMIT_EXCEEDED, "El material supera el tamaño máximo permitido");
    }
  }

  /** Valida que la firma de lo descargado sea la del tipo declarado (T19). CSV,
   * texto, Markdown y HTML no tienen firma: los protegen el SHA-256 y la
   * detección de Tika.
   * @param bytes contenido descargado
   * @param mediaType tipo declarado, ya validado contra el contrato
   * @throws MaterialRejectionException con {@code INVALID_FILE} */
  public void validateDocumentSignature(byte[] bytes, String mediaType) {
    if (SupportedMediaTypes.isText(mediaType)) {
      return;
    }
    if (!FileSignatures.matches(bytes, SupportedMediaTypes.canonical(mediaType))) {
      throw new MaterialRejectionException(
          INVALID_FILE,
          "El material descargado no tiene la firma de un archivo " + mediaType + " válido");
    }
  }

  /** La firma solo distingue ZIP de OLE2: un .xlsx declarado como .docx la
   * pasa. Si el contenido es otro ofimático del contrato, se rechaza.
   * @param mediaType tipo declarado
   * @param detectedType tipo detectado por contenido, o {@code null}
   * @throws MaterialRejectionException con {@code INVALID_FILE} */
  public void validateDetectedOfficeType(String mediaType, String detectedType) {
    String declared = SupportedMediaTypes.canonical(mediaType);
    String detected = SupportedMediaTypes.canonical(detectedType);
    if (declared != null && detected != null
        && SupportedMediaTypes.OFFICE.contains(declared)
        && SupportedMediaTypes.OFFICE.contains(detected)
        && !declared.equals(detected)) {
      throw new MaterialRejectionException(
          INVALID_FILE, "El material declarado como " + declared + " es en realidad " + detected);
    }
  }

  private static String describe(String fileName) {
    return (fileName == null || fileName.isBlank())
        ? "El archivo"
        : "El archivo '" + fileName + "'";
  }

  private static long megabytes(long bytes) {
    return Math.max(1, Math.round(bytes / BYTES_PER_MEGABYTE));
  }
}
