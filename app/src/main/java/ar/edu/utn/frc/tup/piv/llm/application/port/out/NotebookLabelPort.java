package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookLabel;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Puerto de persistencia de etiquetas del cuaderno del alumno. */
public interface NotebookLabelPort {

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @return etiquetas del alumno en ese curso */
  List<NotebookLabel> list(UUID courseCohortId, UUID learnerId);

  /** @param id etiqueta
   * @param courseCohortId curso
   * @param learnerId alumno
   * @return la etiqueta si existe y pertenece al alumno */
  Optional<NotebookLabel> find(UUID id, UUID courseCohortId, UUID learnerId);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param name nombre de la etiqueta
   * @return la etiqueta si ya existe con ese nombre */
  Optional<NotebookLabel> findByName(UUID courseCohortId, UUID learnerId, String name);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param name nombre
   * @param color color opcional
   * @return la etiqueta guardada */
  NotebookLabel insert(UUID courseCohortId, UUID learnerId, String name, String color);

  /** @param id etiqueta
   * @param courseCohortId curso
   * @param learnerId alumno
   * @param name nuevo nombre, o {@code null} si no cambia
   * @param color nuevo color, o {@code null} si no cambia
   * @return la etiqueta actualizada, o vacío si no existe */
  Optional<NotebookLabel> update(UUID id, UUID courseCohortId, UUID learnerId, String name, String color);

  /** @param id etiqueta
   * @param courseCohortId curso
   * @param learnerId alumno
   * @return si existía y se borró */
  boolean delete(UUID id, UUID courseCohortId, UUID learnerId);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param sourceIds fuentes a consultar
   * @return mapa de ID de fuente a lista de nombres de etiquetas asociadas */
  Map<UUID, List<String>> labelNamesBySources(UUID courseCohortId, UUID learnerId, List<UUID> sourceIds);

  /** @param sourceId fuente
   * @param courseCohortId curso
   * @param learnerId alumno
   * @param labelIds etiquetas a asignar
   * @return si la fuente existe y se asignaron las etiquetas */
  boolean assign(UUID sourceId, UUID courseCohortId, UUID learnerId, List<UUID> labelIds);
}
