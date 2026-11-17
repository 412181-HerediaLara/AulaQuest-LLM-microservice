package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyProbePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** "Probar" la key personal de un docente (ADR-029): una inferencia real que,
 * si responde, levanta la suspensión y reinicia la cuenta de fallas. Solo el
 * dueño de la activación puede probarla. */
@Service
public class PersonalKeyProbeService {
  /** Param con la función de la key. */
  private static final String FUNCTION = "function";
  /** Activaciones y su estado. */
  private final PersonalKeyActivationService activations;
  /** Inferencia real con la key. */
  private final PersonalKeyProbePort probes;
  /** Despierta lo que la política retenía en el curso, o {@code null}. */
  private ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup holdWakeup;

  /** @param activationsParam activaciones y su estado
   * @param probesParam inferencia real con la key */
  public PersonalKeyProbeService(PersonalKeyActivationService activationsParam, PersonalKeyProbePort probesParam) {
    this.activations = activationsParam;
    this.probes = probesParam;
  }

  /** @param wakeupParam despierta lo que la política retenía en el curso */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setHoldWakeup(ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup wakeupParam) {
    this.holdWakeup = wakeupParam;
  }

  /** @param course curso
   * @param use función de la key personal
   * @param actor docente que prueba su propia key
   * @return la activación como queda después de la prueba */
  public PersonalKeyActivationService.Entry probe(UUID course, PersonalKeyUse use, CallerIdentity actor) {
    var target = activations.probeTarget(course, use, actor.delegatedUserId());
    probes.probe(target.credentialId(), target.modelId(), actor);
    // La prueba respondió: la key volvió y puede servir lo que estaba retenido.
    if (holdWakeup != null) {
      holdWakeup.wake(course);
    }
    return activations.entryOf(course, use, actor.delegatedUserId())
        .orElseThrow(() -> new CodedException(CatalogCodes.LLM_DEPLOYMENT_NOT_FOUND,
            "La activación ya no existe", Map.of(FUNCTION, use.name())));
  }
}
