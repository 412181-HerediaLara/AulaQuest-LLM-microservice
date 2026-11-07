package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Decide si el @agente atiende menciones de un curso (LLM-S18-H01, #4050).
 * El modo por defecto vive en {@code application.yml}: {@code all} atiende
 * todos salvo los que el docente apagó; {@code per-course} solo los
 * habilitados en {@code course_agent_settings}. */
@Service
public class AgentEnablementService {
  /** Valor de la propiedad que restringe el agente a los cursos habilitados. */
  static final String PER_COURSE = "per-course";

  /** Habilitación persistida por curso. */
  private final AgentEnablementPort enablement;
  /** Si un curso sin fila queda apagado (false: sin fila queda prendido). */
  private final boolean perCourse;
  /** Si el agente atiende menciones en el canal y los foros; apagado, el
   * agente solo responde en el chat 1 a 1 con cada alumno. */
  private final boolean mentions;

  /** Con las menciones prendidas.
   * @param enablementParam habilitación persistida por curso
   * @param modeParam {@code all} o {@code per-course} */
  public AgentEnablementService(AgentEnablementPort enablementParam, String modeParam) {
    this(enablementParam, modeParam, true);
  }

  /** @param enablementParam habilitación persistida por curso
   * @param modeParam {@code all} o {@code per-course}
   * @param mentionsParam si el agente atiende menciones en el canal y los foros */
  @Autowired
  public AgentEnablementService(
      AgentEnablementPort enablementParam,
      @Value("${llm.agent.enablement-mode:all}") String modeParam,
      @Value("${llm.agent.mentions.enabled:false}") boolean mentionsParam) {
    this.enablement = enablementParam;
    this.perCourse =
        modeParam != null && PER_COURSE.equals(modeParam.trim().toLowerCase(Locale.ROOT));
    this.mentions = mentionsParam;
  }

  /** @param courseCohortId curso-cohorte de la mención
   * @return si el agente atiende menciones de ese curso */
  public boolean isEnabled(UUID courseCohortId) {
    if (perCourse) {
      return courseCohortId != null && enablement.isEnabled(courseCohortId);
    }
    return courseCohortId == null || setting(courseCohortId).enabled();
  }

  /** @param courseCohortId curso-cohorte de la mención
   * @return si el agente atiende menciones en el canal y los foros de ese
   *     curso: el curso lo tiene habilitado y las menciones están prendidas */
  public boolean mentionsEnabled(UUID courseCohortId) {
    return mentions && isEnabled(courseCohortId);
  }

  /** @param courseCohortId curso-cohorte
   * @return si el agente atiende el curso y el último cambio guardado; sin
   *     fila, el valor por defecto del modo */
  public AgentEnablementPort.Setting setting(UUID courseCohortId) {
    return enablement.setting(courseCohortId)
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
