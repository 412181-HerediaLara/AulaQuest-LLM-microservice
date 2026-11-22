package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Fuentes propias de los alumnos en el cuaderno. Todo se acota por curso y
 * alumno: una fuente nunca se ve desde otro alumno. */
public interface NotebookSourcePort {

  // Una fuente nueva: curso, alumno dueño, qué es, nombre, dirección (si es
  // un link o un video), su contenido y los identificadores del pedido.
  record NewSource(UUID courseCohortId, UUID learnerId, NotebookSourceKind kind, String name,
      String sourceUrl, Content content, Trace trace) { }

  /** @param hash SHA-256 del contenido, o de la dirección
   * @param mediaType tipo de archivo, o {@code null}
   * @param bytes contenido del archivo, o {@code null} si es un link */
  record Content(String hash, String mediaType, byte[] bytes) { }

  /** @param requestId X-Request-Id del pedido
   * @param traceparent traceparent del pedido */
  record Trace(String requestId, String traceparent) { }

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @return sus fuentes, de la más vieja a la más nueva */
  List<NotebookSource> list(UUID courseCohortId, UUID learnerId);

  /** @param id fuente
   * @param courseCohortId curso
   * @param learnerId alumno
   * @return la fuente, si es de ese alumno en ese curso */
  Optional<NotebookSource> find(UUID id, UUID courseCohortId, UUID learnerId);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param hash hash del contenido o de la dirección
   * @return la fuente ya sumada con ese contenido, si la hay */
  Optional<NotebookSource> findByHash(UUID courseCohortId, UUID learnerId, String hash);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @return cuántas fuentes propias tiene */
  int count(UUID courseCohortId, UUID learnerId);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param kind qué tipo de fuente se cuenta
   * @return cuántas fuentes propias de ese tipo tiene */
  int countByKind(UUID courseCohortId, UUID learnerId, NotebookSourceKind kind);

  /** @param source fuente nueva
   * @return la fuente guardada, en cola */
  NotebookSource insert(NewSource source);

  /** Serializa las altas del alumno en el curso hasta el fin de la transacción;
   * requiere una transacción activa: sin ella el lock se suelta al instante.
   * @param courseCohortId curso
   * @param learnerId alumno */
  void lockOwner(UUID courseCohortId, UUID learnerId);

  /** @param id fuente
   * @param courseCohortId curso
   * @param learnerId alumno
   * @param name nuevo nombre
   * @return si la fuente existe y se renombró */
  boolean rename(UUID id, UUID courseCohortId, UUID learnerId, String name);

  /** Vuelve a la cola una fuente que falló.
   * @param id fuente
   * @param courseCohortId curso
   * @param learnerId alumno
   * @return si estaba fallida y volvió a la cola */
  boolean requeue(UUID id, UUID courseCohortId, UUID learnerId);

  /** @param id fuente
   * @param courseCohortId curso
   * @param learnerId alumno
   * @return si existía y se borró, con sus fragmentos */
  boolean delete(UUID id, UUID courseCohortId, UUID learnerId);

  /** Borra las fuentes de todos los alumnos del curso, al archivarse.
   * @param courseCohortId curso
   * @return cuántas fuentes se borraron */
  int deleteByCohort(UUID courseCohortId);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param ids fuentes del alumno
   * @return las que tienen el archivo original guardado */
  Set<UUID> withOriginal(UUID courseCohortId, UUID learnerId, Collection<UUID> ids);

  /** @param id fuente
   * @param courseCohortId curso
   * @param learnerId alumno
   * @return el archivo original, si es del alumno y se guardó */
  Optional<Original> original(UUID id, UUID courseCohortId, UUID learnerId);

  /** @param name nombre visible de la fuente
   * @param mediaType tipo con que se subió
   * @param bytes el archivo tal cual */
  record Original(String name, String mediaType, byte[] bytes) { }
}
