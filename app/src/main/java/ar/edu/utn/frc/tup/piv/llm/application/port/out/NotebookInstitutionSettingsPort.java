package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lo que guarda el ADMIN del cuaderno, una fila por organización (V303). */
public interface NotebookInstitutionSettingsPort {

  /** @param organizationId organización
   * @return lo guardado, o vacío si nunca guardó nada */
  Optional<Stored> find(UUID organizationId);

  /** @param organizationId organización
   * @param policy lo nuevo, completo
   * @param actor ADMIN que lo cambia
   * @param keepOwnKeyDaily si conserva el tope con key propia de la fila
   * @return lo guardado */
  Stored save(UUID organizationId, NotebookInstitutionPolicy policy, UUID actor, boolean keepOwnKeyDaily);

  /** @param organizationId organización
   * @return cursos de la organización con valores propios del docente */
  List<UUID> customizedCourses(UUID organizationId);

  /** @param policy lo guardado
   * @param updatedBy quién lo guardó
   * @param updatedAt cuándo */
  record Stored(NotebookInstitutionPolicy policy, UUID updatedBy, OffsetDateTime updatedAt) { }
}
