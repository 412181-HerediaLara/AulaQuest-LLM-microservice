package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseFunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.AfterCommit;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.CourseFunctionPolicyException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyHistoryEntry;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PolicyHistoryAction;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Aplica los cambios de modo vencidos (ADR-032, decisión 7) y anota APPLIED
 * en el historial, sin borrar la fila. Una política por transacción con
 * {@code FOR UPDATE SKIP LOCKED} y la organización de la fila fijada.
 */
@Component
public class FunctionPolicyActivationWorker {
  /** Motivo del registro APPLIED. */
  static final String APPLIED_REASON = "Cambio programado aplicado al vencer su fecha";
  /** Avisos y fallas del ciclo. */
  private static final Logger LOG = LoggerFactory.getLogger(FunctionPolicyActivationWorker.class);

  /** Políticas con cambio vencido. */
  private final FunctionPolicyPort policies;
  /** Historial solo de inserción. */
  private final FunctionPolicyHistoryPort history;
  /** Organización de cada política aplicada. */
  private final OrganizationScopeContext organizations;
  /** Una transacción por política: el candado dura hasta que termina. */
  private final TransactionTemplate transactions;
  /** Reloj contra el que vencen los cambios. */
  private final Clock clock;
  /** Tope de políticas por ciclo. */
  private final int batchSize;
  /** Avisos in-app del cambio aplicado, o {@code null}. */
  private TeacherNoticePort notices;
  /** Despierta lo retenido al volver a ORGANIZATION, o {@code null}. */
  private AiHoldWakeup wakeup;
  /** Excepciones de curso con cambios vencidos. */
  private CourseFunctionPolicyPort coursePolicies;

  /**
   * @param policiesParam políticas con cambio vencido
   * @param historyParam historial solo de inserción
   * @param organizationsParam organización de cada política aplicada
   * @param transactionManager administrador de transacciones del datasource
   * @param batchSizeParam tope de políticas por ciclo
   */
  @Autowired
  public FunctionPolicyActivationWorker(
      FunctionPolicyPort policiesParam,
      FunctionPolicyHistoryPort historyParam,
      OrganizationScopeContext organizationsParam,
      PlatformTransactionManager transactionManager,
      @Value("${llm.function-policy.activation.batch-size:50}") int batchSizeParam) {
    this(policiesParam, historyParam, organizationsParam, transactionManager, batchSizeParam, Clock.systemUTC());
  }

  FunctionPolicyActivationWorker(
      FunctionPolicyPort policiesParam,
      FunctionPolicyHistoryPort historyParam,
      OrganizationScopeContext organizationsParam,
      PlatformTransactionManager transactionManager,
      int batchSizeParam,
      Clock clockParam) {
    this.policies = policiesParam;
    this.history = historyParam;
    this.organizations = organizationsParam;
    this.transactions = new TransactionTemplate(transactionManager);
    this.batchSize = batchSizeParam;
    this.clock = clockParam;
  }

  /** @param noticesParam avisos in-app del cambio de modo */
  @Autowired(required = false)
  void setNotices(TeacherNoticePort noticesParam) {
    this.notices = noticesParam;
  }

  /** @param wakeupParam despertador de lo retenido por la política */
  @Autowired(required = false)
  void setWakeup(AiHoldWakeup wakeupParam) {
    this.wakeup = wakeupParam;
  }

  /** @param coursePoliciesParam políticas por curso con cambios vencidos */
  @Autowired(required = false)
  void setCoursePolicies(CourseFunctionPolicyPort coursePoliciesParam) {
    this.coursePolicies = coursePoliciesParam;
  }

  /** Aplica las políticas vencidas, de a una por transacción. Una que falla
   * queda pendiente para el próximo ciclo y corta este, para no repetirla. */
  @Scheduled(
      fixedDelayString = "${llm.function-policy.activation.delay-ms:60000}",
      initialDelayString = "${llm.function-policy.activation.initial-delay-ms:60000}")
  public void applyDue() {
    try {
      for (int applied = 0; applied < batchSize && Boolean.TRUE.equals(transactions.execute(s -> applyNext()));
          applied++) {
        LOG.debug("Política aplicada en este ciclo [n={}]", applied + 1);
      }
    } catch (RuntimeException failure) {
      LOG.warn("Activación de políticas pospuesta [motivo={}]", failure.getClass().getSimpleName());
    }
  }

  // Aplicado el cambio: a ORGANIZATION avisa a los dueños de keys y despierta
  // lo retenido; a otro modo, a los dueños de la función y al ADMIN que lo pidió.
  private void announce(FunctionAvailabilityPolicy applied, FunctionMode mode, UUID requestedBy) {
    if (mode == FunctionMode.ORGANIZATION) {
      if (notices != null) {
        notices.returnedToOrganization(applied.organizationId(), applied.function(), applied.version());
      }
      if (wakeup != null) {
        AfterCommit.run(wakeup::review);
      }
    } else if (notices != null) {
      notices.modeChanged(applied.organizationId(), applied.function(), mode, requestedBy, applied.version());
    }
  }

  /** @return si tomó y aplicó una política; falso si no quedan vencidas */
  private boolean applyNext() {
    Instant now = clock.instant();
    var due = policies.lockNextDue(now);
    if (due.isPresent()) {
      FunctionAvailabilityPolicy policy = due.get();
      try (var ignored = organizations.bindOrganization(policy.organizationId())) {
        var pending = policy.pending();
        var applied = policies.applyPending(policy.organizationId(), policy.function(), policy.version());
        history.append(new FunctionPolicyHistoryEntry(policy.organizationId(), policy.function(),
            PolicyHistoryAction.APPLIED, policy.mode(), pending.mode(), applied.fallbackToOrganization(),
            applied.fallbackCapUsd(), applied.fallbackCapPeriod(), applied.aiHoldHours(), pending.effectiveAt(),
            null, APPLIED_REASON, null, null));
        LOG.info("Política de función aplicada [organization={}, function={}, previousMode={}, newMode={},"
            + " effectiveAt={}, requestedBy={}, version={}]", policy.organizationId(), policy.function(),
            policy.mode(), pending.mode(), pending.effectiveAt(), pending.requestedBy(), applied.version());
        announce(applied, pending.mode(), pending.requestedBy());
        if (pending.mode() != FunctionMode.ORGANIZATION && applied.fallbackToOrganization()
            && !policy.fallbackToOrganization() && wakeup != null) {
          // Se habilitó el respaldo programado: lo retenido puede salir.
          AfterCommit.run(wakeup::review);
        }
      }
      return true;
    }
    return applyNextCourse(now);
  }

  private boolean applyNextCourse(Instant now) {
    if (coursePolicies == null) {
      return false;
    }
    var due = coursePolicies.lockNextDue(now);
    if (due.isEmpty()) {
      return false;
    }
    CourseFunctionPolicyException exception = due.get();
    FunctionAvailabilityPolicy current = exception.policy();
    try (var ignored = organizations.bindOrganization(exception.organizationId())) {
      var pending = current.pending();
      FunctionMode appliedMode = exception.pendingRemoval()
          ? policies.find(exception.organizationId(), exception.function())
              .orElseGet(() -> FunctionAvailabilityPolicy.defaultFor(exception.organizationId(), exception.function()))
              .effectiveAt(now).orElse(FunctionMode.ORGANIZATION)
          : pending.mode();
      String reason = exception.pendingRemoval()
          ? history.listCourse(exception.organizationId(), exception.function(), exception.courseCohortId()).reversed()
              .stream().filter(entry -> entry.action() == PolicyHistoryAction.SCHEDULED
                  && pending.effectiveAt().equals(entry.effectiveAt()))
              .map(FunctionPolicyHistoryEntry::reason).findFirst().orElse("Baja programada aplicada")
          : APPLIED_REASON;
      var applied = coursePolicies.applyPending(new CourseFunctionPolicyPort.Apply(exception.courseCohortId(),
          exception.organizationId(), exception.function(), current.version()));
      history.append(new FunctionPolicyHistoryEntry(exception.organizationId(), exception.function(),
          exception.pendingRemoval() ? PolicyHistoryAction.REMOVED : PolicyHistoryAction.APPLIED,
          current.mode(), appliedMode, applied.policy().fallbackToOrganization(), applied.policy().fallbackCapUsd(),
          applied.policy().fallbackCapPeriod(), current.aiHoldHours(), pending.effectiveAt(), pending.requestedBy(),
          reason, null, exception.courseCohortId()));
      if (notices != null) {
        notices.courseModeChanged(new TeacherNoticePort.CourseModeChange(exception.organizationId(),
            exception.courseCohortId(), exception.function(), appliedMode, applied.policy().version(), null));
      }
      if (wakeup != null) {
        AfterCommit.run(wakeup::review);
      }
    }
    return true;
  }
}
