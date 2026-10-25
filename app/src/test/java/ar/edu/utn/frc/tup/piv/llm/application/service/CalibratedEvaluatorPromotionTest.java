package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionOperations;

class CalibratedEvaluatorPromotionTest {
  private final CalibrationCredentialPort deployments = mock(CalibrationCredentialPort.class);
  private final ModelAssignmentService assignments = mock(ModelAssignmentService.class);
  private final CalibrationAuditPort audit = mock(CalibrationAuditPort.class);
  private final EvaluationMetrics metrics = mock(EvaluationMetrics.class);
  private final CalibratedEvaluatorPromotion promotion =
      new CalibratedEvaluatorPromotion(deployments, assignments,
          TransactionOperations.withoutTransaction(), audit, metrics, true);

  @Test
  void verifiesActivatesAndAssignsTheEvaluatorInThatOrder() {
    UUID deployment = UUID.randomUUID();
    UUID run = UUID.randomUUID();

    promotion.promote(deployment, run);

    var order = inOrder(deployments, assignments);
    order.verify(deployments).markVerifiedByCalibration(deployment);
    order.verify(deployments).activate(deployment);
    var actor = ArgumentCaptor.forClass(CallerIdentity.class);
    order.verify(assignments).replaceSingle(eq(ModelFunction.EVALUATOR), eq(deployment), actor.capture());
    assertThat(actor.getValue().serviceId()).isEqualTo("llm-service");
    assertThat(actor.getValue().delegatedUserId()).isNull();
    assertThat(actor.getValue().requestId()).isEqualTo("institutional-calibration-" + run);
    assertThat(auditedAction(audit)).isEqualTo("EVALUATOR_PROMOTED");
  }

  // La calibración no se toca, pero la key personal de un docente nunca llega a ser el evaluador global.
  @Test
  void aTeachersPersonalKeyIsNeverVerifiedActivatedNorAssignedAsTheEvaluator() {
    UUID deployment = UUID.randomUUID();
    when(deployments.isPersonalKey(deployment)).thenReturn(true);

    promotion.promote(deployment, UUID.randomUUID());

    verify(deployments, never()).markVerifiedByCalibration(any());
    verify(deployments, never()).activate(any());
    verify(assignments, never()).replaceSingle(any(), any(), any());
    verify(metrics).recordPromotionFailure();
    assertThat(auditedAction(audit)).isEqualTo("EVALUATOR_PROMOTION_FAILED");
    assertThat(auditedReason(audit)).isEqualTo("LLM_DEPLOYMENT_FOREIGN_SCOPE");
  }

  // Un candidato que no se puede activar (sin tarjeta, archivado) dejaba la
  // corrida PASSED y solo un log: ahora queda auditado y medido, sin asignar.
  @Test
  void aCandidateThatCannotBeActivatedKeepsTheCurrentEvaluatorAndLeavesATrace() {
    UUID deployment = UUID.randomUUID();
    doThrow(new CodedException("LLM_CANDIDATE_NOT_ACTIVATABLE", "no activable"))
        .when(deployments).activate(deployment);

    promotion.promote(deployment, UUID.randomUUID());

    verify(assignments, never()).replaceSingle(any(), any(), any());
    verify(metrics).recordPromotionFailure();
    assertThat(auditedAction(audit)).isEqualTo("EVALUATOR_PROMOTION_FAILED");
    assertThat(auditedReason(audit)).isEqualTo("LLM_CANDIDATE_NOT_ACTIVATABLE");
  }

  // Si la reasignación falla, la activación ya quedó confirmada y el fallo deja
  // un rastro (auditoría + métrica + log): no se propaga ni deshace la activación.
  @Test
  void anAssignmentFailureKeepsTheActivationAndRecordsTheFailure() {
    UUID deployment = UUID.randomUUID();
    doThrow(new IllegalArgumentException("El modelo no existe"))
        .when(assignments).replaceSingle(any(), any(), any());

    promotion.promote(deployment, UUID.randomUUID());

    verify(deployments).markVerifiedByCalibration(deployment);
    verify(deployments).activate(deployment);
    verify(metrics).recordPromotionFailure();
    assertThat(auditedAction(audit)).isEqualTo("EVALUATOR_PROMOTION_FAILED");
  }

  // El rastro de auditoría persiste el motivo: un fallo con código del catálogo deja ese
  // código, no el nombre genérico de la clase.
  @Test
  void aCodedAssignmentFailureAuditsTheCatalogCode() {
    UUID deployment = UUID.randomUUID();
    doThrow(new CodedException("LLM_DEPLOYMENT_NOT_FOUND", "El modelo no existe"))
        .when(assignments).replaceSingle(any(), any(), any());

    promotion.promote(deployment, UUID.randomUUID());

    assertThat(auditedReason(audit)).isEqualTo("LLM_DEPLOYMENT_NOT_FOUND");
  }

  @Test
  void anUncodedAssignmentFailureStillAuditsTheExceptionName() {
    UUID deployment = UUID.randomUUID();
    doThrow(new IllegalArgumentException("El modelo no existe"))
        .when(assignments).replaceSingle(any(), any(), any());

    promotion.promote(deployment, UUID.randomUUID());

    assertThat(auditedReason(audit)).isEqualTo("IllegalArgumentException");
  }

  // Con el interruptor apagado (default) la corrida aprobada verifica y activa,
  // pero no toca la asignación de EVALUATOR de la plataforma: audita la activación
  // (EVALUATOR_ACTIVATED), no una reasignación, para que el detalle no diga NONE.
  @Test
  void withTheSwitchOffThePassedRunActivatesWithoutReassigningTheEvaluator() {
    UUID deployment = UUID.randomUUID();
    var disabled = new CalibratedEvaluatorPromotion(deployments, assignments,
        TransactionOperations.withoutTransaction(), audit, metrics, false);

    disabled.promote(deployment, UUID.randomUUID());

    var order = inOrder(deployments);
    order.verify(deployments).markVerifiedByCalibration(deployment);
    order.verify(deployments).activate(deployment);
    verify(assignments, never()).replaceSingle(any(), any(), any());
    verify(metrics, never()).recordPromotionFailure();
    assertThat(auditedAction(audit)).isEqualTo("EVALUATOR_ACTIVATED");
  }

  private static String auditedReason(CalibrationAuditPort audit) {
    var event = ArgumentCaptor.forClass(CalibrationAuditPort.AuditEvent.class);
    verify(audit).append(event.capture());
    return event.getValue().metadata().action().reasonCode();
  }

  private static String auditedAction(CalibrationAuditPort audit) {
    var event = ArgumentCaptor.forClass(CalibrationAuditPort.AuditEvent.class);
    verify(audit).append(event.capture());
    return event.getValue().metadata().action().action();
  }
}
