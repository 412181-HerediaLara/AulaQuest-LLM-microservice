package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Cola de lectura de las fuentes propias, sobre PostgreSQL con {@code SKIP
 * LOCKED}: varias instancias pueden correr el worker a la vez. */
public interface NotebookIngestionQueuePort {

  /** @param source la fuente tomada
   * @param token marca del reclamo: solo quien la tiene puede cerrar la fuente
   * @param attempts intentos hechos, contando este
   * @param bytes contenido del archivo, o {@code null} si es link o video
   * @param organizationId organización dueña de la fuente
   * @param mediaType tipo de archivo o de nota, o {@code null} si es link o video */
  record Claim(NotebookSource source, UUID token, int attempts, byte[] bytes,
      UUID organizationId, String mediaType) {
    /** Una fuente sin tipo declarado.
     * @param sourceParam la fuente tomada
     * @param tokenParam marca del reclamo
     * @param attemptsParam intentos hechos, contando este
     * @param bytesParam contenido del archivo, o {@code null} si es link o video
     * @param organizationIdParam organización dueña de la fuente */
    public Claim(NotebookSource sourceParam, UUID tokenParam, int attemptsParam, byte[] bytesParam,
        UUID organizationIdParam) {
      this(sourceParam, tokenParam, attemptsParam, bytesParam, organizationIdParam, null);
    }
  }

  /** @param pageNumber página de la que sale
   * @param chunkIndex orden dentro de la fuente
   * @param content texto del fragmento
   * @param vector su vector */
  record ChunkRow(int pageNumber, int chunkIndex, String content, float[] vector) { }

  /** Correlación de la subida de una fuente.
   * @param requestId request de la subida
   * @param traceparent traza W3C de la subida */
  record UploadTrace(String requestId, String traceparent) { }

  /** @param sourceId fuente
   * @return la correlación guardada al subirla, si quedó */
  Optional<UploadTrace> uploadTrace(UUID sourceId);

  /** @param lease cuánto vale el reclamo antes de que otro worker pueda tomarla
   * @return la próxima fuente lista, marcada en lectura */
  Optional<Claim> claimNext(Duration lease);

  /** Guarda los fragmentos y deja la fuente lista.
   * @param id fuente
   * @param token marca del reclamo
   * @param chunks fragmentos con su vector
   * @param model modelo de embeddings que los generó
   * @return {@code false} si la fuente se borró o el reclamo ya no es de quien llama */
  boolean complete(UUID id, UUID token, List<ChunkRow> chunks, String model);

  /** Vuelve a la cola, para intentar más tarde.
   * @param id fuente
   * @param token marca del reclamo
   * @param backoff espera hasta el próximo intento
   * @return {@code false} si el reclamo ya no es de quien llama */
  boolean retryLater(UUID id, UUID token, Duration backoff);

  /** Deja la fuente fallida, con su motivo.
   * @param id fuente
   * @param token marca del reclamo
   * @param code motivo interno
   * @param keepUpload si se conservan los bytes, porque se puede reintentar
   * @return {@code false} si el reclamo ya no es de quien llama */
  boolean fail(UUID id, UUID token, String code, boolean keepUpload);
}
