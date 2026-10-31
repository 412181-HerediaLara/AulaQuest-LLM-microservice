package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.Objects;
import java.util.UUID;

/** Fragmento indexado de un documento RAG.
 * @param identity identidad y pertenencia del fragmento
 * @param location ubicación textual del fragmento
 * @param content contenido vectorizable y puntaje de similitud */
public record DocumentChunk(
    @JsonUnwrapped Identity identity,
    @JsonUnwrapped Location location,
    @JsonUnwrapped Content content) {

  /** Constructor defensivo: los tres grupos semánticos son obligatorios. */
  public DocumentChunk {
    Objects.requireNonNull(identity, "identity es obligatorio");
    Objects.requireNonNull(location, "location es obligatorio");
    Objects.requireNonNull(content, "content es obligatorio");
  }

  /** Identidad y pertenencia del fragmento.
   * @param id identificador del fragmento
   * @param courseCohortId cohorte propietaria
   * @param documentId identificador del documento fuente */
  public record Identity(UUID id, UUID courseCohortId, UUID documentId) {
    /** Constructor defensivo: la identidad completa es obligatoria, porque
     * {@code courseCohortId} es la clave de partición obligatoria de la plataforma. */
    public Identity {
      Objects.requireNonNull(id, "id es obligatorio");
      Objects.requireNonNull(courseCohortId, "courseCohortId es obligatorio");
      Objects.requireNonNull(documentId, "documentId es obligatorio");
    }
  }

  /** @param documentName documento fuente
   * @param pageNumber página
   * @param chunkIndex índice
   * @param sectionTitle sección
   * @param sourcePath ruta en el repositorio
   * @param sourceRevision commit SHA */
  public record Location(
      String documentName,
      int pageNumber,
      int chunkIndex,
      String sectionTitle,
      String sourcePath,
      String sourceRevision) {

    /** Compatibilidad: ubicación sin título de sección (LLM-EP09-H10 previo).
     * @param documentNameParam nombre del documento fuente
     * @param pageNumberParam página de origen
     * @param chunkIndexParam índice secuencial del fragmento */
    public Location(String documentNameParam, int pageNumberParam, int chunkIndexParam) {
      this(documentNameParam, pageNumberParam, chunkIndexParam, null, null, null);
    }

    /** Compatibilidad: ubicación sin metadata de repositorio.
     * @param documentNameParam nombre del documento fuente
     * @param pageNumberParam página de origen
     * @param chunkIndexParam índice secuencial del fragmento
     * @param sectionTitleParam título de la sección */
    public Location(
        String documentNameParam,
        int pageNumberParam,
        int chunkIndexParam,
        String sectionTitleParam) {
      this(documentNameParam, pageNumberParam, chunkIndexParam, sectionTitleParam, null, null);
    }
  }

  /** Contenido vectorizable y puntaje de similitud. El texto puede ser nulo:
   * un chunk recuperado sin contenido se cita como extracto vacío.
   * @param text texto indexado del fragmento, o {@code null}
   * @param similarityScore similitud calculada contra una consulta
   * @param pageType tipo de página de origen (HU #3989), o {@code null}
   * @param imageRef referencia a la imagen, o {@code null} */
  public record Content(
      @com.fasterxml.jackson.annotation.JsonProperty("content") String text,
      double similarityScore,
      String pageType,
      String imageRef) {

    /** Compatibilidad: contenido sin clasificación de página.
     * @param textParam texto indexado del fragmento
     * @param similarityScoreParam similitud calculada */
    public Content(String textParam, double similarityScoreParam) {
      this(textParam, similarityScoreParam, null, null);
    }
  }

  /** Crea un fragmento a partir de sus grupos semánticos.
   * @param identity identidad del fragmento y documento
   * @param location ubicación textual del fragmento
   * @param content contenido y similitud calculada
   * @return el fragmento inmutable creado */
  public static DocumentChunk of(Identity identity, Location location, Content content) {
    return new DocumentChunk(identity, location, content);
  }

  /** @param courseCohortId cohorte propietaria
   * @param documentId identificador del documento fuente
   * @param documentName nombre del documento fuente
   * @param pageNumber página donde se originó el fragmento
   * @param chunkIndex índice secuencial dentro del documento
   * @param content texto del fragmento */
  public static DocumentChunk nuevo(
      UUID courseCohortId, UUID documentId, String documentName, int pageNumber, int chunkIndex, String content) {
    return of(new Identity(UUID.randomUUID(), courseCohortId, documentId),
        new Location(documentName, pageNumber, chunkIndex), new Content(content, 0.0));
  }

  /** @param sectionTitle título de la sección de origen, o {@code null}
   * @return una copia de este fragmento con su sección (LLM-EP09-H10) */
  public DocumentChunk conSeccion(String sectionTitle) {
    return new DocumentChunk(
        identity,
        new Location(
            location.documentName(),
            location.pageNumber(),
            location.chunkIndex(),
            sectionTitle,
            location.sourcePath(),
            location.sourceRevision()),
        content);
  }

  /** @param sourcePath ruta del archivo dentro del repositorio, o {@code null}
   * @param sourceRevision commit SHA del repositorio, o {@code null}
   * @return una copia de este fragmento con su origen en el repositorio */
  public DocumentChunk conFuente(String sourcePath, String sourceRevision) {
    return new DocumentChunk(
        identity,
        new Location(
            location.documentName(),
            location.pageNumber(),
            location.chunkIndex(),
            location.sectionTitle(),
            sourcePath,
            sourceRevision),
        content);
  }

  /** @param score similitud calculada contra una consulta
   * @return una copia de este fragmento con la similitud actualizada */
  public DocumentChunk conSimilitud(double score) {
    return new DocumentChunk(
        identity,
        location,
        new Content(content.text(), score, content.pageType(), content.imageRef()));
  }

  /** @param text contenido depurado del fragmento
   * @return una copia de este fragmento con el contenido indicado */
  public DocumentChunk conContenido(String text) {
    return new DocumentChunk(
        identity,
        location,
        new Content(text, content.similarityScore(), content.pageType(), content.imageRef()));
  }

  /** @param index índice secuencial dentro del documento
   * @return una copia de este fragmento con el índice indicado */
  public DocumentChunk conIndice(int index) {
    return new DocumentChunk(
        identity,
        new Location(
            location.documentName(),
            location.pageNumber(),
            index,
            location.sectionTitle(),
            location.sourcePath(),
            location.sourceRevision()),
        content);
  }

  /** @param pageType tipo de página de origen
   * @param imageRef referencia al objeto de la imagen
   * @return una copia de este fragmento con su clasificación visual */
  public DocumentChunk conClasificacion(String pageType, String imageRef) {
    return new DocumentChunk(
        identity, location, new Content(content.text(), content.similarityScore(), pageType, imageRef));
  }

  /** @return el tipo de página de origen, o {@code null} */
  public String pageType() {
    return content.pageType();
  }

  /** @return la referencia al objeto de la imagen, o {@code null} */
  public String imageRef() {
    return content.imageRef();
  }

  /** @return el identificador del fragmento */
  public UUID id() {
    return identity.id();
  }

  /** @return la cohorte propietaria del fragmento */
  public UUID courseCohortId() {
    return identity.courseCohortId();
  }

  /** @return el identificador del documento fuente */
  public UUID documentId() {
    return identity.documentId();
  }

  /** @return el nombre del documento fuente, o {@code null} si no se conoce */
  public String documentName() {
    return location.documentName();
  }

  /** @return la página del documento donde se originó el fragmento */
  public int pageNumber() {
    return location.pageNumber();
  }

  /** @return el índice secuencial del fragmento dentro del documento */
  public int chunkIndex() {
    return location.chunkIndex();
  }

  /** @return el título de la sección de origen, o {@code null} (LLM-EP09-H10) */
  public String sectionTitle() {
    return location.sectionTitle();
  }

  /** @return la ruta del archivo dentro del repositorio, o {@code null} */
  public String sourcePath() {
    return location.sourcePath();
  }

  /** @return el commit SHA del repositorio, o {@code null} */
  public String sourceRevision() {
    return location.sourceRevision();
  }

  /** @return el texto indexado del fragmento, o {@code null} si no se conservó */
  public String contentText() {
    return content.text();
  }

  /** @return la similitud calculada del fragmento contra una consulta */
  public double similarityScore() {
    return content.similarityScore();
  }
}
