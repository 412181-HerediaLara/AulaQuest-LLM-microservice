package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Si el curso tiene activada la key de un docente para una función del
 * asistente. Con la función en "solo key del docente", esa activación es la
 * que deja pasar el paso; el modelo, el tope y el respaldo los decide después
 * la política al invocar. */
@Component
public class AssistantTeacherKeys {
  /** Activaciones de keys personales por curso. */
  private final PersonalKeyRouting keys;

  /** @param keysParam activaciones de keys personales por curso */
  public AssistantTeacherKeys(PersonalKeyRouting keysParam) {
    this.keys = keysParam;
  }

  /** @param function función del nivel de asistencia
   * @param course curso del intento
   * @param student alumno que pregunta, o {@code null} si no hay uno
   * @return si hay una activación del docente en el curso para esa función,
   *     esté o no usable ahora */
  public boolean activated(ModelFunction function, UUID course, UUID student) {
    return course != null && PersonalKeyUse.of(AiCallDomain.ASSISTANT, function)
        .map(use -> keys.inspect(use, new AiCallAttribution(AiCallDomain.ASSISTANT, course, student)).present())
        .orElse(false);
  }
}
