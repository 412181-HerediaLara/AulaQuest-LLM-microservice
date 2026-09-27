package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Objects;
import java.util.UUID;

/** Fragmento indexado de un documento RAG. */
@JsonIgnoreProperties(ignoreUnknown = true)
public final class DocumentChunk {

  /** Identificador único del fragmento. */
  private final UUID idValue;
  /** Identificador del documento fuente. */
  private final UUID documentIdValue;
  /** Nombre del documento fuente. */
  private final String documentNameValue;
  /** Página de origen del fragmento. */
  private final int pageNumberValue;
  /** Índice secuencial dentro del documento. */
  private final int chunkIndexValue;
  /** Texto indexado del fragmento. */
  private final String contentValue;
  /** Similitud calculada contra la consulta. */
  private final double similarityScoreValue;

  @JsonCreator
  DocumentChunk(
      @JsonProperty("id") UUID idParam,
      @JsonProperty("documentId") UUID documentIdParam,
      @JsonProperty("documentName") String documentNameParam,
      @JsonProperty("pageNumber") int pageNumberParam,
      @JsonProperty("chunkIndex") int chunkIndexParam,
      @JsonProperty("content") String contentParam,
      @JsonProperty("similarityScore") double similarityScoreParam) {
    this.idValue = idParam;
    this.documentIdValue = documentIdParam;
    this.documentNameValue = documentNameParam;
    this.pageNumberValue = pageNumberParam;
    this.chunkIndexValue = chunkIndexParam;
    this.contentValue = contentParam;
    this.similarityScoreValue = similarityScoreParam;
  }

  /**
   * Identidad estable de un fragmento y su documento.
   *
   * @param id identificador del fragmento
   * @param documentId identificador del documento fuente
   */
  public record Identity(UUID id, UUID documentId) { }

  /**
   * Ubicación textual de un fragmento dentro de un documento.
   *
   * @param documentName nombre del documento fuente
   * @param pageNumber página de origen
   * @param chunkIndex índice secuencial del fragmento
   */
  public record Location(String documentName, int pageNumber, int chunkIndex) { }

  /**
   * Contenido vectorizable y puntaje de similitud.
   *
   * @param text texto indexado del fragmento
   * @param similarityScore similitud calculada contra una consulta
   */
  public record Content(String text, double similarityScore) { }

  /**
   * Crea un fragmento a partir de sus grupos semánticos.
   *
   * @param identity identidad del fragmento y documento
   * @param location ubicación textual del fragmento
   * @param content contenido y similitud calculada
   * @return el fragmento inmutable creado
   */
  public static DocumentChunk of(Identity identity, Location location, Content content) {
    return new DocumentChunk(
        identity.id(),
        identity.documentId(),
        location.documentName(),
        location.pageNumber(),
        location.chunkIndex(),
        content.text(),
        content.similarityScore());
  }

  /** @param documentId identificador del documento fuente
   * @param documentName nombre del documento fuente
   * @param pageNumber página del documento donde se originó el fragmento
   * @param chunkIndex índice secuencial del fragmento dentro del documento
   * @param content texto del fragmento
   * @return un fragmento nuevo, con id generado y similitud en 0 */
  public static DocumentChunk nuevo(
      UUID documentId, String documentName, int pageNumber, int chunkIndex, String content) {
    return of(
        new Identity(UUID.randomUUID(), documentId),
        new Location(documentName, pageNumber, chunkIndex),
        new Content(content, 0.0));
  }

  /** @param score similitud calculada contra una consulta
   * @return una copia de este fragmento con la similitud actualizada */
  public DocumentChunk conSimilitud(double score) {
    return of(
        new Identity(idValue, documentIdValue),
        new Location(documentNameValue, pageNumberValue, chunkIndexValue),
        new Content(contentValue, score));
  }

  /** @return identificador único del fragmento */
  @JsonProperty("id")
  public UUID id() {
    return idValue;
  }

  /** @return identificador del documento fuente */
  @JsonProperty("documentId")
  public UUID documentId() {
    return documentIdValue;
  }

  /** @return nombre del documento fuente */
  @JsonProperty("documentName")
  public String documentName() {
    return documentNameValue;
  }

  /** @return página de origen del fragmento */
  @JsonProperty("pageNumber")
  public int pageNumber() {
    return pageNumberValue;
  }

  /** @return índice secuencial dentro del documento */
  @JsonProperty("chunkIndex")
  public int chunkIndex() {
    return chunkIndexValue;
  }

  /** @return texto indexado del fragmento */
  @JsonProperty("content")
  public String content() {
    return contentValue;
  }

  /** @return similitud calculada contra la consulta */
  @JsonProperty("similarityScore")
  public double similarityScore() {
    return similarityScoreValue;
  }

  @Override
  public boolean equals(Object other) {
    if (this == other) {
      return true;
    }
    if (!(other instanceof DocumentChunk chunk)) {
      return false;
    }
    return pageNumberValue == chunk.pageNumberValue
        && chunkIndexValue == chunk.chunkIndexValue
        && Double.compare(similarityScoreValue, chunk.similarityScoreValue) == 0
        && Objects.equals(idValue, chunk.idValue)
        && Objects.equals(documentIdValue, chunk.documentIdValue)
        && Objects.equals(documentNameValue, chunk.documentNameValue)
        && Objects.equals(contentValue, chunk.contentValue);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        idValue,
        documentIdValue,
        documentNameValue,
        pageNumberValue,
        chunkIndexValue,
        contentValue,
        similarityScoreValue);
  }

  @Override
  public String toString() {
    return "DocumentChunk[id="
        + idValue
        + ", documentId="
        + documentIdValue
        + ", documentName="
        + documentNameValue
        + ", pageNumber="
        + pageNumberValue
        + ", chunkIndex="
        + chunkIndexValue
        + ", content="
        + contentValue
        + ", similarityScore="
        + similarityScoreValue
        + ']';
  }
}
