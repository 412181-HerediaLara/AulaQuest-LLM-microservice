package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/** Etiqueta para organizar las fuentes propias del cuaderno del alumno.
 *
 * @param id identificador de la etiqueta
 * @param courseCohortId curso
 * @param learnerId alumno dueño
 * @param name nombre visible
 * @param color color opcional (hex o token)
 * @param createdAt cuándo se creó */
public record NotebookLabel(
    UUID id,
    UUID courseCohortId,
    UUID learnerId,
    String name,
    String color,
    OffsetDateTime createdAt) {

  /** Constructor defensivo: nombre no vacío. */
  public NotebookLabel {
    Objects.requireNonNull(id, "id es obligatorio");
    Objects.requireNonNull(courseCohortId, "courseCohortId es obligatorio");
    Objects.requireNonNull(learnerId, "learnerId es obligatorio");
    Objects.requireNonNull(name, "name es obligatorio");
    name = name.strip();
    if (name.isBlank()) {
      throw new IllegalArgumentException("name no puede ser blanco");
    }
  }
}
