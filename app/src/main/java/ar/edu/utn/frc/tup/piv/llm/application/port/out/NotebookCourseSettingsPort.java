package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy.Overrides;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/** Lo que fija el docente del cuaderno de cada curso (V293): topes de
 * archivos y límite de interacciones. */
public interface NotebookCourseSettingsPort {

  /** @param overrides lo fijado; cada campo en {@code null} deja el default
   * @param updatedBy quién lo cambió
   * @param updatedAt cuándo */
  record Stored(Overrides overrides, UUID updatedBy, OffsetDateTime updatedAt) { }

  /** @param courseCohortId curso
   * @return lo que fijó el docente, si fijó algo */
  Optional<Stored> find(UUID courseCohortId);

  /** @param courseCohortId curso
   * @param overrides lo nuevo
   * @param updatedBy docente que lo cambia
   * @return lo guardado */
  Stored save(UUID courseCohortId, Overrides overrides, UUID updatedBy);

  /** @param courseCohortId curso que vuelve a los defaults
   * @return si había algo fijado */
  boolean delete(UUID courseCohortId);
}
