package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Decisión de cada curso sobre la plantilla institucional vigente. */
public interface InstitutionalAdoptionPort {
  /** @param courseId curso
   * @param rubricVersionId plantilla institucional
   * @return lo que decidió el curso sobre esa plantilla, si decidió */
  Optional<Decision> find(UUID courseId, UUID rubricVersionId);

  /** @param courseId curso
   * @param decision plantilla, decisión y autor */
  void save(UUID courseId, Decision decision);

  /** Decisión del curso.
   * @param rubricVersionId plantilla institucional
   * @param accepted si la aceptó
   * @param decidedBy docente que decidió
   * @param decidedAt cuándo
   */
  record Decision(UUID rubricVersionId, boolean accepted, UUID decidedBy, Instant decidedAt) { }
}
