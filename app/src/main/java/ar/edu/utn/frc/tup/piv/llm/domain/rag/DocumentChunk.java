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
    public Identity {
      Objects.requireNonNull(courseCohortId, "courseCohortId es obligatorio");
      Objects.requireNonNull(documentId, "documentId es obligatorio");
    }
  }

  /** Ubicación textual del fragmento dentro de un documento.
   * @param documentName nombre del documento fuente
   * @param pageNumber página de origen
   * @param chunkIndex índice secuencial del fragmento */
  public record Location(String documentName, int pageNumber, int chunkIndex) {
    public Location {
      Objects.requireNonNull(documentName, "documentName es obligatorio");
    }
  }

  /** Contenido vectorizable y puntaje de similitud.
   * @param text texto indexado del fragmento
   * @param similarityScore similitud calculada contra una consulta */
  public record Content(@com.fasterxml.jackson.annotation.JsonProperty("content") String text, double similarityScore) {
    public Content {
      Objects.requireNonNull(text, "text es obligatorio");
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
   * @param pageNumber página del documento donde se originó el fragmento
   * @param chunkIndex índice secuencial del fragmento dentro del documento
   * @param content texto del fragmento
   * @return un fragmento nuevo, con id generado y similitud en 0 */
  public static DocumentChunk nuevo(
      UUID courseCohortId, UUID documentId, String documentName, int pageNumber, int chunkIndex, String content) {
    return new DocumentChunk(
        new Identity(UUID.randomUUID(), courseCohortId, documentId),
        new Location(documentName, pageNumber, chunkIndex),
        new Content(content, 0.0));
  }

  /** @param score similitud calculada contra una consulta
   * @return una copia de este fragmento con la similitud actualizada */
  public DocumentChunk conSimilitud(double score) {
    return new DocumentChunk(
        identity,
        location,
        new Content(content.text(), score));
  }

  public UUID id() { return identity.id(); }
  public UUID courseCohortId() { return identity.courseCohortId(); }
  public UUID documentId() { return identity.documentId(); }
  public String documentName() { return location.documentName(); }
  public int pageNumber() { return location.pageNumber(); }
  public int chunkIndex() { return location.chunkIndex(); }
  public String contentText() { return content.text(); }
  public double similarityScore() { return content.similarityScore(); }
}
