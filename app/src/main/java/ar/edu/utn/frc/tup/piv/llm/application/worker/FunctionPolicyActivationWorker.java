package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyHistoryEntry;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PolicyHistoryAction;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Consolida los cambios de modo programados que ya vencieron (ADR-032,
 * decisión 7): el modo pasa al programado, se limpia el cambio, sube la
 * versión y el historial agrega APPLIED. La fila nunca se borra. El resolver
 * ya aplica un pendiente vencido sin esperar a este worker; acá solo se
 * deja la fila y el historial al día.
 *
 * <p>Toma una política por transacción con {@code FOR UPDATE SKIP LOCKED}:
 * si dos instancias corren a la vez, cada fila la aplica una sola. Antes de
 * escribir fija la organización de la fila.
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

  /** @return si tomó y aplicó una política; falso si no quedan vencidas */
  private boolean applyNext() {
    Instant now = clock.instant();
    var due = policies.lockNextDue(now);
    if (due.isEmpty()) {
      return false;
    }
    FunctionAvailabilityPolicy policy = due.get();
    try (var ignored = organizations.bindOrganization(policy.organizationId())) {
      var pending = policy.pending();
      var applied = policies.applyPending(policy.organizationId(), policy.function(), policy.version());
      history.append(new FunctionPolicyHistoryEntry(policy.organizationId(), policy.function(),
          PolicyHistoryAction.APPLIED, policy.mode(), pending.mode(), applied.fallbackToOrganization(),
          applied.fallbackCapUsd(), applied.fallbackCapPeriod(), applied.aiHoldHours(), pending.effectiveAt(),
          null, APPLIED_REASON, null));
      LOG.info("Política de función aplicada [organization={}, function={}, previousMode={}, newMode={},"
          + " effectiveAt={}, requestedBy={}, version={}]", policy.organizationId(), policy.function(),
          policy.mode(), pending.mode(), pending.effectiveAt(), pending.requestedBy(), applied.version());
    }
    return true;
  }
}
