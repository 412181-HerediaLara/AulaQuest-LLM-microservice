package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import java.util.Optional;
import java.util.UUID;

/** Prompt detallado aprobado de cada versión de rúbrica del curso. */
public interface RubricDetailedPromptPort {

  /** @param courseId curso dueño de la rúbrica
   * @param versionId versión de rúbrica
   * @return su estado (DRAFT, PUBLISHED, SUPERSEDED), si es del curso */
  Optional<String> stateOf(UUID courseId, UUID versionId);

  /** @param courseId curso dueño de la rúbrica
   * @param versionId versión de rúbrica
   * @return el prompt aprobado, si lo hay */
  Optional<ApprovedDetailedPrompt> find(UUID courseId, UUID versionId);

  /** Guarda el prompt solo si la versión sigue en borrador.
   * @param courseId curso dueño de la rúbrica
   * @param prompt prompt aprobado
   * @return si se guardó */
  boolean approve(UUID courseId, ApprovedDetailedPrompt prompt);
}
