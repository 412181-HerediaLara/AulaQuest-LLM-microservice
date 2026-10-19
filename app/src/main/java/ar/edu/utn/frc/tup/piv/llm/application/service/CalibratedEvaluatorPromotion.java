package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Hace del modelo que aprobó la calibración institucional el modelo de
 * EVALUATOR: sin esto la corrida activaba el deployment pero el evaluador
 * seguía con la asignación anterior. La reasignación tiene su propio
 * interruptor, apagado por defecto: reemplaza el evaluador de toda la
 * plataforma y se enciende solo donde se acordó. */
@Service
public class CalibratedEvaluatorPromotion {
  /** Actor de sistema que se pasa a la asignación. `function_model_config` solo
   * persiste `updated_by_user_id` (nulo = sin usuario), así que el `serviceId` y
   * el `request_id` no se guardan en una auditoría propia. */
  private static final String SERVICE_ID = "llm-service";

  /** Estado de los deployments candidatos. */
  private final CalibrationCredentialPort deployments;

  /** Reemplazo atómico de la asignación de una función. */
  private final ModelAssignmentService assignments;

  /** Si la corrida aprobada también reasigna EVALUATOR. */
  private final boolean assignEvaluator;

  /** @param deploymentsParam estado de los deployments candidatos
   * @param assignmentsParam asignaciones de modelo por función
   * @param assignEvaluatorParam si la corrida aprobada reasigna EVALUATOR */
  public CalibratedEvaluatorPromotion(
      CalibrationCredentialPort deploymentsParam,
      ModelAssignmentService assignmentsParam,
      @Value("${llm.calibrations.promote-evaluator.enabled:false}") boolean assignEvaluatorParam) {
    this.deployments = deploymentsParam;
    this.assignments = assignmentsParam;
    this.assignEvaluator = assignEvaluatorParam;
  }

  /** Verifica y activa el deployment y, con el interruptor encendido, lo
   * asigna a EVALUATOR, todo en una transacción.
   * @param deploymentId deployment que pasó la calibración
   * @param runId corrida institucional que lo aprobó */
  @Transactional
  public void promote(UUID deploymentId, UUID runId) {
    deployments.markVerifiedByCalibration(deploymentId);
    deployments.activate(deploymentId);
    if (!assignEvaluator) {
      return;
    }
    var actor = new CallerIdentity(SERVICE_ID, null, "institutional-calibration-" + runId, null);
    assignments.replaceSingle(ModelFunction.EVALUATOR, deploymentId, actor);
  }
}
