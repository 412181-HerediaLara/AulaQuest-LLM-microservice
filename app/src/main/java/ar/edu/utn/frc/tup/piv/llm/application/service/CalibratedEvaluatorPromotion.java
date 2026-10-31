package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/** Hace del modelo que aprobó la calibración institucional el modelo de
 * EVALUATOR: sin esto la corrida activaba el deployment pero el evaluador
 * seguía con la asignación anterior. La reasignación tiene su propio
 * interruptor, apagado por defecto: reemplaza el evaluador de toda la
 * plataforma y se enciende solo donde se acordó. */
@Service
public class CalibratedEvaluatorPromotion {
  /** Logger para una reasignación que no se pudo aplicar. */
  private static final Logger LOG = LoggerFactory.getLogger(CalibratedEvaluatorPromotion.class);
  /** Actor de sistema que se pasa a la asignación. `function_model_config` solo
   * persiste `updated_by_user_id` (nulo = sin usuario), así que el `serviceId` y
   * el `request_id` no se guardan en una auditoría propia. */
  private static final String SERVICE_ID = "llm-service";
  /** Actor de sistema de la auditoría: `audit_events.actor_user_id` es NOT NULL. */
  private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
  /** Acción auditada cuando la reasignación se aplica. */
  private static final String PROMOTED_ACTION = "EVALUATOR_PROMOTED";
  /** Acción auditada cuando la reasignación falla. */
  private static final String PROMOTION_FAILED_ACTION = "EVALUATOR_PROMOTION_FAILED";
  /** Acción auditada cuando el deployment quedó activo y la reasignación
   * está apagada. */
  private static final String ACTIVATED_ACTION = "EVALUATOR_ACTIVATED";

  /** Estado de los deployments candidatos. */
  private final CalibrationCredentialPort deployments;

  /** Reemplazo atómico de la asignación de una función. */
  private final ModelAssignmentService assignments;

  /** Verifica y activa el deployment en una transacción propia. */
  private final TransactionOperations transactions;

  /** Bitácora append-only de la calibración; deja la corrida que cambió EVALUATOR. */
  private final CalibrationAuditPort audit;

  /** Métrica de reasignaciones que fallaron (rastro consultable). */
  private final EvaluationMetrics metrics;

  /** Si la corrida aprobada también reasigna EVALUATOR. */
  private final boolean assignEvaluator;

  /** @param deploymentsParam estado de los deployments candidatos
   * @param assignmentsParam asignaciones de modelo por función
   * @param transactionsParam transacción de verificación y activación
   * @param auditParam bitácora de auditoría de calibración
   * @param metricsParam métrica del evaluador
   * @param assignEvaluatorParam si la corrida aprobada reasigna EVALUATOR */
  public CalibratedEvaluatorPromotion(
      CalibrationCredentialPort deploymentsParam,
      ModelAssignmentService assignmentsParam,
      TransactionOperations transactionsParam,
      CalibrationAuditPort auditParam,
      EvaluationMetrics metricsParam,
      @Value("${llm.calibrations.promote-evaluator.enabled:false}") boolean assignEvaluatorParam) {
    this.deployments = deploymentsParam;
    this.assignments = assignmentsParam;
    this.transactions = transactionsParam;
    this.audit = auditParam;
    this.metrics = metricsParam;
    this.assignEvaluator = assignEvaluatorParam;
  }

  /** Verifica y activa el deployment y, con el interruptor encendido, lo asigna
   * a EVALUATOR. La verificación y la activación se confirman primero: una
   * reasignación que falla no las deshace y deja un registro consultable.
   * @param deploymentId deployment que pasó la calibración
   * @param runId corrida institucional que lo aprobó */
  public void promote(UUID deploymentId, UUID runId) {
    // La key personal de un docente nunca es el evaluador de la plataforma.
    if (deployments.isPersonalKey(deploymentId)) {
      var rejection = new CodedException(CatalogCodes.LLM_DEPLOYMENT_FOREIGN_SCOPE,
          "La key personal de un docente no se promueve a evaluador", Map.of("deploymentId", deploymentId));
      metrics.recordPromotionFailure();
      auditFailure(deploymentId, runId, rejection);
      LOG.error("El deployment {} de la corrida {} es de una key personal: no se activa ni se asigna", deploymentId,
          runId);
      return;
    }
    try {
      transactions.executeWithoutResult(status -> {
        deployments.markVerifiedByCalibration(deploymentId);
        deployments.activate(deploymentId);
      });
    } catch (RuntimeException failure) {
      // La corrida ya quedó PASSED: sin este rastro, un candidato que no se
      // puede activar parecía promovido y el evaluador seguía siendo el
      // anterior.
      metrics.recordPromotionFailure();
      auditFailure(deploymentId, runId, failure);
      LOG.error("No se pudo activar el deployment {} que aprobó la corrida {}: el evaluador no cambió",
          deploymentId, runId, failure);
      return;
    }
    if (!assignEvaluator) {
      // Sin rastro, una activación exitosa se leía como corrida anterior al
      // registro.
      auditSuccess(ACTIVATED_ACTION, deploymentId, runId);
      return;
    }
    try {
      var actor = new CallerIdentity(SERVICE_ID, null, "institutional-calibration-" + runId, null);
      assignments.replaceSingle(ModelFunction.EVALUATOR, deploymentId, actor);
    } catch (RuntimeException failure) {
      metrics.recordPromotionFailure();
      auditFailure(deploymentId, runId, failure);
      LOG.error(
          "No se pudo reasignar EVALUATOR al deployment {} de la corrida {}: queda activo y"
              + " verificado, pero la asignación global no cambió",
          deploymentId, runId, failure);
      return;
    }
    auditSuccess(PROMOTED_ACTION, deploymentId, runId);
  }

  /** Audita la activación o la reasignación aplicada. Un fallo de auditoría no
   * revierte lo ya hecho, solo se registra.
   * @param action acción auditada
   * @param deploymentId deployment activado o asignado
   * @param runId corrida que lo aprobó */
  private void auditSuccess(String action, UUID deploymentId, UUID runId) {
    try {
      recordAudit(action, deploymentId, runId, null);
    } catch (RuntimeException auditFailure) {
      LOG.error("No se pudo auditar la reasignación de EVALUATOR de la corrida {}", runId,
          auditFailure);
    }
  }

  private void auditFailure(UUID deploymentId, UUID runId, RuntimeException failure) {
    try {
      String reason = failure instanceof CodedException coded
          ? coded.code() : failure.getClass().getSimpleName();
      recordAudit(PROMOTION_FAILED_ACTION, deploymentId, runId, reason);
    } catch (RuntimeException auditFailure) {
      LOG.error("No se pudo auditar el fallo de reasignación de EVALUATOR de la corrida {}", runId,
          auditFailure);
    }
  }

  private void recordAudit(String action, UUID deploymentId, UUID runId, String reasonCode) {
    audit.append(new CalibrationAuditPort.AuditEvent(UUID.randomUUID(),
        new CalibrationAuditPort.AuditMetadata(
            new CalibrationAuditPort.AuditScope(null, null, runId),
            new CalibrationAuditPort.AuditActor(SYSTEM_ACTOR, "SYSTEM"),
            new CalibrationAuditPort.AuditAction(action, reasonCode),
            new CalibrationAuditPort.AuditCorrelation("institutional-calibration-" + runId, null),
            new CalibrationAuditPort.AuditEvidence(
                new CalibrationAuditPort.AuditIntegrity(CalibrationAuditPort.MIN_EVENT_VERSION, null),
                Map.of("deploymentId", deploymentId.toString()), Instant.now()))));
  }
}
