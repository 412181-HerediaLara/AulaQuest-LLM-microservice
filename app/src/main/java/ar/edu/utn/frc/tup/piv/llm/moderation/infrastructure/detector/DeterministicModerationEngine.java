package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.detector;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.DeterministicModerationPort;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/** Motor determinista de moderación (T5 - Evidencia de tarea SMART):
 * Implementación principal del puerto de dominio DeterministicModerationPort
 * delegando en CompositeModerationDetector con política de corte temprano y
 * seguridad anti-filtrado de reglas. */
@Component
@Primary
// EP-08 H03-08: fuera de todo POST /decisions; se borra en H03-09.
@Deprecated(since = "EP-08")
public class DeterministicModerationEngine implements DeterministicModerationPort {

  /** Detector composite que ejecuta la cadena de detectores con corte. */
  private final CompositeModerationDetector compositeDetector;

  /** @param compositeDetectorParam detector composite que ejecuta la cadena */
  public DeterministicModerationEngine(CompositeModerationDetector compositeDetectorParam) {
    this.compositeDetector = compositeDetectorParam;
  }

  /** Delega la evaluación en {@link CompositeModerationDetector}. No pensado
   * para extensión.
   * @param messageId identificador del mensaje
   * @param text texto a moderar
   * @param courseId identificador del curso (para umbrales específicos)
   * @return decisión de moderación (ALLOW o BLOCK) */
  @Override
  public ModerationDecision evaluate(String messageId, String text, String courseId) {
    return compositeDetector.evaluate(messageId, text, courseId);
  }

  /** No pensado para extensión.
   * @return el detector composite que ejecuta la cadena de detectores */
  public CompositeModerationDetector getCompositeDetector() {
    return compositeDetector;
  }
}
