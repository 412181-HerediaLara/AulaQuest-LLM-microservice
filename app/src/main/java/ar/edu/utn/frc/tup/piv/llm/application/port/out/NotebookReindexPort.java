package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.IntFunction;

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
   * @return {@code false} si cambió o ya no es suyo; falla sin un vector por chunk */
  boolean replaceVectors(UUID sourceId, UUID token, List<float[]> vectors, String model);

  /** Suma un fallo a la fuente y corre su reclamo según los fallos seguidos.
   * @param sourceId fuente
   * @param token marca del reclamo
   * @param waitAfter espera según los fallos seguidos, desde 1
   * @return los fallos seguidos, o vacío si el reclamo ya no es suyo */
  OptionalInt postponeAfterFailure(UUID sourceId, UUID token, IntFunction<Duration> waitAfter);
}
