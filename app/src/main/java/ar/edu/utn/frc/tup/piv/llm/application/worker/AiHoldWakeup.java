package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiHoldPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorPolicyHold;
import ar.edu.utn.frc.tup.piv.llm.application.service.RowOrganizationScope;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Despierta los trabajos de IA que la política retenía (fase 4a, ADR-032):
 * evaluaciones diferidas y prácticos en espera. Se llama ante un "Probar"
 * exitoso de la key, una activación o la rotación de la key, y revisa todo cada
 * 5 minutos para cubrir lo que no avisa (paso a ORGANIZATION, respaldo
 * habilitado, fin de una suspensión). Despertar es idempotente: lo que la
 * política siga cortando vuelve a retenerse sin prorrogar su plazo. */
@Component
public class AiHoldWakeup {
  /** Logger del despertador; nunca recibe transcripciones. */
  private static final Logger LOG = LoggerFactory.getLogger(AiHoldWakeup.class);

  /** Trabajos retenidos. */
  private final AiHoldPort holds;
  /** Retención de política del evaluador, para saber si sigue cortando. */
  private final EvaluatorPolicyHold evaluator;
  /** Organización del curso mientras se despierta. */
  private final RowOrganizationScope rows;
  /** Cursos que mira por pasada. */
  private final int batchSize;

  /** @param holdsParam trabajos retenidos
   * @param evaluatorParam retención de política del evaluador
   * @param rowsParam organización del curso
   * @param batchSizeParam cursos que mira por pasada */
  @Autowired
  public AiHoldWakeup(AiHoldPort holdsParam, EvaluatorPolicyHold evaluatorParam, RowOrganizationScope rowsParam,
      @Value("${llm.ai-hold.wakeup.batch-size:100}") int batchSizeParam) {
    this.holds = holdsParam;
    this.evaluator = evaluatorParam;
    this.rows = rowsParam;
    this.batchSize = batchSizeParam;
  }

  /** Revisa todo lo retenido: cada 5 minutos. */
  @Scheduled(initialDelayString = "${llm.ai-hold.wakeup.delay-ms:300000}",
      fixedDelayString = "${llm.ai-hold.wakeup.delay-ms:300000}")
  public void review() {
    holds.heldEvaluationCohorts(batchSize).forEach(this::safely);
    holds.heldPracticalCohorts(batchSize).forEach(this::safely);
  }

  /** Despierta lo retenido de un curso cuya key o política cambió. Nunca falla
   * al llamador: el cambio que lo disparó ya está hecho y la revisión de cada
   * 5 minutos recoge lo que se pierda acá.
   * @param course curso de la key o de la política que cambió */
  public void wake(UUID course) {
    safely(course);
  }

  private void safely(UUID course) {
    try {
      rows.run(course, () -> wakeCourse(course));
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo despertar lo retenido del curso {}: {}", course, failure.getClass().getSimpleName());
    }
  }

  // Un práctico retoma su turno y su worker vuelve a decidir; una evaluación
  // vuelve a la cola solo si la política ya la deja servir.
  private void wakeCourse(UUID course) {
    int practicals = holds.wakePracticals(course);
    int evaluations = evaluator.holdFor(course, null).isEmpty() ? holds.wakeEvaluations(course) : 0;
    if (practicals + evaluations > 0) {
      LOG.info("Despertados por cambio de key o política: curso={} prácticos={} evaluaciones={}", course,
          practicals, evaluations);
    }
  }
}
