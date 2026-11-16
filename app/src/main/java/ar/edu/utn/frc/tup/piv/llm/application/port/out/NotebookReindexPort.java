package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Cola de reindexado de las fuentes propias del cuaderno cuyo vector es de un
 * modelo de embeddings distinto del activo en la cohorte. Los bytes del archivo
 * ya no existen, así que se vuelve a vectorizar el texto guardado. */
public interface NotebookReindexPort {

  /** @param sourceId fuente tomada
   * @param token marca del reclamo: solo quien la tiene puede cerrarla
   * @param courseCohortId cohorte dueña
   * @param organizationId organización dueña
   * @param contents texto de sus fragmentos, en orden */
  record Stale(UUID sourceId, UUID token, UUID courseCohortId, UUID organizationId, List<String> contents) {
    /** Copia defensiva del texto. */
    public Stale {
      contents = List.copyOf(contents);
    }
  }

  /** @param lease vigencia del reclamo, y espera antes de reintentar
   * @return la próxima fuente con vector de otro modelo, si la hay */
  Optional<Stale> claimStale(Duration lease);

  /** Reemplaza los vectores de la fuente y la deja con el modelo nuevo.
   * @param sourceId fuente
   * @param token marca del reclamo
   * @param vectors un vector por fragmento, en el orden del texto
   * @param model modelo que los generó
   * @return {@code false} si la fuente cambió o el reclamo ya no es suyo */
  boolean replaceVectors(UUID sourceId, UUID token, List<float[]> vectors, String model);

  /** Corre el reclamo vigente para no reintentar antes de la espera.
   * @param sourceId fuente
   * @param token marca del reclamo
   * @param wait cuánto esperar antes de volver a tomarla
   * @return {@code false} si el reclamo ya no es suyo */
  boolean postpone(UUID sourceId, UUID token, Duration wait);
}
