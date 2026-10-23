package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Decide si el @agente atiende menciones de un curso (LLM-S18-H01, #4050).
 * El modo por defecto vive en {@code application.yml}: {@code all} atiende
 * todos; {@code per-course} solo los habilitados en
 * {@code course_agent_settings}. */
@Service
public class AgentEnablementService {
  /** Valor de la propiedad que restringe el agente a los cursos habilitados. */
  static final String PER_COURSE = "per-course";

  /** Habilitación persistida por curso. */
  private final AgentEnablementPort enablement;
  /** Si se consulta la habilitación por curso (false: todos habilitados). */
  private final boolean perCourse;

  /** @param enablementParam habilitación persistida por curso
   * @param modeParam {@code all} o {@code per-course} */
  public AgentEnablementService(
      AgentEnablementPort enablementParam,
      @Value("${llm.agent.enablement-mode:all}") String modeParam) {
    this.enablement = enablementParam;
    this.perCourse =
        modeParam != null && PER_COURSE.equals(modeParam.trim().toLowerCase(Locale.ROOT));
  }

  /** @param courseCohortId curso-cohorte de la mención
   * @return si el agente atiende menciones de ese curso */
  public boolean isEnabled(UUID courseCohortId) {
    return !perCourse || (courseCohortId != null && enablement.isEnabled(courseCohortId));
  }

  /** @param courseCohortId curso-cohorte
   * @return si el agente atiende el curso y el último cambio guardado; sin
   *     fila, el valor por defecto del modo */
  public AgentEnablementPort.Setting setting(UUID courseCohortId) {
    return enablement.setting(courseCohortId)
        .map(saved -> new AgentEnablementPort.Setting(!perCourse || saved.enabled(), saved.updatedAt(),
            saved.updatedBy()))
        .orElseGet(() -> new AgentEnablementPort.Setting(!perCourse, null, null));
  }

  /** @param courseCohortId curso-cohorte
   * @param enabled si el agente queda habilitado
   * @param actorUserId docente que lo cambió
   * @return la configuración como queda */
  public AgentEnablementPort.Setting change(UUID courseCohortId, boolean enabled, UUID actorUserId) {
    enablement.save(courseCohortId, enabled,
        Objects.requireNonNull(actorUserId, "actorUserId es obligatorio").toString());
    return setting(courseCohortId);
  }
}
