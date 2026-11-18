package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceSelection;
import java.util.Optional;
import java.util.UUID;

/** Selección de fuentes de cada conversación del cuaderno (V281). La
 * conversación por defecto es implícita: su selección es la de
 * {@code conversationId} nulo. */
public interface NotebookSelectionPort {

  /** @param courseCohortId cohorte
   * @param learnerId alumno dueño
   * @param conversationId conversación, o {@code null} para la de por defecto
   * @return lo guardado, o vacío si todavía no eligió nada */
  Optional<NotebookSourceSelection> find(UUID courseCohortId, UUID learnerId, UUID conversationId);

  /** Guarda la selección, reemplazando la que hubiera.
   * @param courseCohortId cohorte
   * @param learnerId alumno dueño
   * @param conversationId conversación, o {@code null} para la de por defecto
   * @param selection selección a guardar */
  void save(UUID courseCohortId, UUID learnerId, UUID conversationId, NotebookSourceSelection selection);
}
