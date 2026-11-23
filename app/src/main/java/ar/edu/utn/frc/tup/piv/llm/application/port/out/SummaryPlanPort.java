package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Planes de los resúmenes del cuaderno (V330, SDD 22): uno por mensaje summary
 * del alumno. */
public interface SummaryPlanPort {

  /** Un plan guardado.
   * @param messageId resumen al que pertenece
   * @param plan el plan
   * @param version sube con cada retoque a mano
   * @param updatedAt cuándo cambió por última vez */
  record Stored(UUID messageId, SummaryPlan plan, int version, OffsetDateTime updatedAt) { }

  /** Dónde está un resumen del alumno.
   * @param messageId resumen
   * @param conversationId conversación, o {@code null} si es la por defecto
   * @param latest si es el último resumen de su conversación */
  record SummaryRef(UUID messageId, UUID conversationId, boolean latest) { }

  /** Guarda el plan de un resumen nuevo; si ya tenía uno no lo pisa.
   * @param courseCohortId cohorte
   * @param learnerId alumno
   * @param messageId resumen
   * @param plan el plan */
  void save(UUID courseCohortId, UUID learnerId, UUID messageId, SummaryPlan plan);

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param messageId resumen
   * @return el plan de ese resumen, si es del alumno y tiene uno */
  Optional<Stored> find(UUID courseCohortId, UUID learnerId, UUID messageId);

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param messageIds resúmenes
   * @return los planes que hay, por mensaje */
  Map<UUID, Stored> findAll(UUID courseCohortId, UUID learnerId, Collection<UUID> messageIds);

  // Reemplaza el plan solo si sigue en la versión que leyó el alumno.
  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param messageId resumen
   * @param plan plan nuevo
   * @param expectedVersion versión que leyó
   * @return el plan guardado, o vacío si cambió mientras tanto */
  Optional<Stored> update(UUID courseCohortId, UUID learnerId, UUID messageId, SummaryPlan plan,
      int expectedVersion);

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param messageId mensaje
   * @return dónde está ese resumen, si es un resumen del alumno */
  Optional<SummaryRef> summary(UUID courseCohortId, UUID learnerId, UUID messageId);

  /** @param courseCohortId cohorte que se archiva
   * @return cuántos planes se borraron */
  int deleteByCohort(UUID courseCohortId);
}
