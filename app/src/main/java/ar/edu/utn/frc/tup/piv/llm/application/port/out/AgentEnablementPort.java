package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/** Habilitación del @agente por curso-cohorte (LLM-S18-H01, #4050). */
public interface AgentEnablementPort {
  /** @param courseCohortId curso-cohorte de la mención
   * @return {@code true} si el curso tiene el agente habilitado; un curso sin
   *     configuración no lo tiene */
  boolean isEnabled(UUID courseCohortId);

  /** @param courseCohortId curso-cohorte
   * @return la configuración guardada, o vacía si el curso no tiene fila */
  default Optional<Setting> setting(UUID courseCohortId) {
    return Optional.empty();
  }

  /** @param courseCohortId curso-cohorte
   * @param enabled si el agente queda habilitado
   * @param updatedBy quién hizo el cambio */
  default void save(UUID courseCohortId, boolean enabled, String updatedBy) {
    throw new UnsupportedOperationException("La habilitación no se puede cambiar acá");
  }

  /** @param enabled si el agente está habilitado
   * @param updatedAt último cambio
   * @param updatedBy quién lo hizo */
  record Setting(boolean enabled, OffsetDateTime updatedAt, String updatedBy) { }
}
