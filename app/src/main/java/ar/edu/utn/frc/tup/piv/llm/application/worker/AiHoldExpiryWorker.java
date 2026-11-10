package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiHoldPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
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
  /** Avisos in-app de lo que pasa a manual, o {@code null}. */
  private TeacherNoticePort notices;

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

  /** @param noticesParam avisos in-app de lo que pasa a manual */
  @Autowired(required = false)
  void setNotices(TeacherNoticePort noticesParam) {
    this.notices = noticesParam;
  }

  /** Vence lo retenido cuyo plazo pasó. */
  @Scheduled(initialDelayString = "${llm.ai-hold.expiry.delay-ms:60000}",
      fixedDelayString = "${llm.ai-hold.expiry.delay-ms:60000}")
  public void expire() {
    List<DeferredRetryEntry> moved = new ArrayList<>();
    try {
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
        moved.addAll(expired);
      }
    } finally {
      announce(moved);
    }
  }

  // Un aviso por curso y pasada (adenda §6.10), no uno por evaluación: el
  // docente se entera de cuántas pasaron a manual. Si el aviso falla, las
  // evaluaciones ya vencidas siguen vencidas.
  private void announce(List<DeferredRetryEntry> moved) {
    if (notices == null || moved.isEmpty()) {
      return;
    }
    Map<UUID, List<DeferredRetryEntry>> byCourse = new LinkedHashMap<>();
    moved.forEach(entry -> byCourse.computeIfAbsent(entry.attempt().courseCohortId(), id -> new ArrayList<>())
        .add(entry));
    byCourse.forEach((course, entries) -> {
      try {
        transactions.executeWithoutResult(status -> notices.gradingMovedToManual(entries.get(0).organizationId(),
            course, ModelFunction.EVALUATOR, entries.size(), batchId(entries)));
      } catch (RuntimeException failure) {
        LOG.warn("No se pudo avisar las correcciones pasadas a manual [tipo={}]",
            failure.getClass().getSimpleName());
      }
    });
  }

  private static String batchId(List<DeferredRetryEntry> entries) {
    return entries.stream().map(entry -> entry.attempt().attemptId().toString()).sorted()
        .collect(Collectors.joining(","));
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
