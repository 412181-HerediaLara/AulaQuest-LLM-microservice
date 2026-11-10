package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiHoldPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Vence las evaluaciones retenidas más allá de {@code ai_hold_until}: pasan a
 * {@code RETRY_EXHAUSTED} y se anuncian como cualquier agotamiento. Los
 * prácticos vencen en {@code PracticalInferenceWorker.expireHolds}. Toma las
 * filas con {@code FOR UPDATE SKIP LOCKED} y fija la organización de cada una. */
@Component
public class AiHoldExpiryWorker {
  /** Logger del worker; nunca recibe transcripciones. */
  private static final Logger LOG = LoggerFactory.getLogger(AiHoldExpiryWorker.class);

  /** Trabajos retenidos. */
  private final AiHoldPort holds;
  /** Eventos de salida del evaluador. */
  private final EvaluationOutcomeRecorder recorder;
  /** Organización de cada fila mientras se anuncia. */
  private final OrganizationScopeContext organizationScope;
  /** Una transacción por fila: el cambio de estado y su aviso van juntos. */
  private final TransactionTemplate transactions;
  /** Filas que vence por pasada. */
  private final int batchSize;

  /** @param holdsParam trabajos retenidos
   * @param recorderParam eventos de salida del evaluador
   * @param organizationScopeParam organización de cada fila
   * @param transactionManager administrador de transacciones del datasource
   * @param batchSizeParam filas que vence por pasada */
  @Autowired
  public AiHoldExpiryWorker(AiHoldPort holdsParam, EvaluationOutcomeRecorder recorderParam,
      OrganizationScopeContext organizationScopeParam, PlatformTransactionManager transactionManager,
      @Value("${llm.ai-hold.expiry.batch-size:50}") int batchSizeParam) {
    this.holds = holdsParam;
    this.recorder = recorderParam;
    this.organizationScope = organizationScopeParam;
    this.transactions = new TransactionTemplate(transactionManager);
    this.batchSize = batchSizeParam;
  }

  /** Vence lo retenido cuyo plazo pasó. */
  @Scheduled(initialDelayString = "${llm.ai-hold.expiry.delay-ms:60000}",
      fixedDelayString = "${llm.ai-hold.expiry.delay-ms:60000}")
  public void expire() {
    for (int done = 0; done < batchSize; done++) {
      List<DeferredRetryEntry> expired;
      try {
        expired = transactions.execute(status -> expireOne());
      } catch (RuntimeException failure) {
        // La fila queda retenida y se reintenta en la próxima pasada.
        LOG.error("No se pudo vencer una evaluación retenida [tipo={}]", failure.getClass().getSimpleName());
        return;
      }
      if (expired == null || expired.isEmpty()) {
        return;
      }
    }
  }

  // Una fila por transacción: si el aviso falla se deshace también el cambio de
  // estado y la fila sigue retenida.
  private List<DeferredRetryEntry> expireOne() {
    List<DeferredRetryEntry> expired = holds.expireEvaluations(1);
    for (DeferredRetryEntry entry : expired) {
      LOG.warn("La retención del intento {} venció: pasa a corrección manual [cohorte={}]",
          entry.attempt().attemptId(), entry.attempt().courseCohortId());
      try (var ignored = organizationScope.bindOrganization(entry.organizationId())) {
        recorder.recordRetryExhausted(entry);
      }
    }
    return expired;
  }
}
