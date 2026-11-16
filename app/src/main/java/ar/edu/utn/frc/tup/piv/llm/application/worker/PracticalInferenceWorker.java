package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.service.RowOrganizationScope;
import ar.edu.utn.frc.tup.piv.llm.application.inference.ExecuteInference;
import ar.edu.utn.frc.tup.piv.llm.application.inference.ExpireHeldInference;
import ar.edu.utn.frc.tup.piv.llm.application.inference.PracticalInferenceEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.inference.ReconcileInference;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceCorrelation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Ejecuta las inferencias aceptadas o en espera, reconcilia las que quedaron
 * en vuelo (también tras un reinicio), vence las retenidas y purga salidas
 * vencidas. Nunca reenvía lo que pudo haberse generado: solo vuelve a correr
 * lo que está en espera. */
@Component
@PracticalInferenceEnabled
public class PracticalInferenceWorker {
  /** Logger del worker; nunca recibe pedidos ni salidas. */
  private static final Logger LOG = LoggerFactory.getLogger(PracticalInferenceWorker.class);

  /** Operaciones guardadas, de donde se toman los turnos. */
  private final InferenceOperationRepository operations;
  /** Ejecución de una operación. */
  private final ExecuteInference execute;
  /** Reconciliación de una operación incierta. */
  private final ReconcileInference reconciliation;
  /** Vencimiento de la retención de política. */
  private final ExpireHeldInference expiry;
  /** Cuántas operaciones toma por ciclo y qué espera fija entre turnos. */
  private final Batch batch;
  /** Reloj de la purga. */
  private final Clock clock;
  /** Organización del curso de cada operación mientras avanza. */
  private final RowOrganizationScope rows;
  /** Avisos in-app de lo que pasa a manual, o {@code null}. */
  private TeacherNoticePort notices;

  // Parámetros: operaciones guardadas, ejecución, reconciliación, vencimiento
  // de las retenidas, operaciones por ciclo, espera antes de volver a mirar una
  // operación y organización del curso de cada una.
  @Autowired
  PracticalInferenceWorker(InferenceOperationRepository operationsParam, ExecuteInference executeParam,
      ReconcileInference reconcileParam, ExpireHeldInference expiryParam,
      @Value("${llm.inference.practical.batch-size:10}") int batchSize,
      @Value("${llm.inference.practical.retry-backoff:PT60S}") Duration backoff, RowOrganizationScope rowsParam) {
    this(operationsParam, new Steps(executeParam, reconcileParam, expiryParam), new Batch(batchSize, backoff),
        Clock.systemUTC(), rowsParam);
  }

  PracticalInferenceWorker(InferenceOperationRepository operationsParam, Steps steps, Batch batchParam,
      Clock clockParam, RowOrganizationScope rowsParam) {
    this.operations = operationsParam;
    this.execute = steps.execute();
    this.reconciliation = steps.reconcile();
    this.expiry = steps.expiry();
    this.batch = batchParam;
    this.clock = clockParam;
    this.rows = rowsParam;
  }

  /** @param noticesParam avisos in-app de los prácticos que pasan a manual */
  @Autowired(required = false)
  void setNotices(TeacherNoticePort noticesParam) {
    this.notices = noticesParam;
  }

  /** Ejecuta lo aceptado o en espera cuyo turno llegó. */
  @Scheduled(initialDelayString = "${llm.inference.practical.poll-delay-ms:1000}",
      fixedDelayString = "${llm.inference.practical.poll-delay-ms:1000}")
  public void dispatch() {
    each(operations.claimRunnable(batch.size(), batch.backoff()), execute::execute);
  }

  /** Reconcilia lo incierto y lo despachado cuyo plazo venció. */
  @Scheduled(initialDelayString = "${llm.inference.practical.reconcile-delay-ms:30000}",
      fixedDelayString = "${llm.inference.practical.reconcile-delay-ms:30000}")
  public void reconcile() {
    each(operations.claimUnresolved(batch.size(), batch.backoff()), reconciliation::reconcile);
  }

  /** Falla con AI_UNAVAILABLE_MANUAL lo retenido más allá de su plazo. */
  @Scheduled(initialDelayString = "${llm.inference.practical.hold-expiry-delay-ms:60000}",
      fixedDelayString = "${llm.inference.practical.hold-expiry-delay-ms:60000}")
  public void expireHolds() {
    Map<UUID, List<String>> moved = new LinkedHashMap<>();
    each(operations.claimExpiredHolds(batch.size(), batch.backoff()), key -> {
      if (expiry.expire(key)) {
        moved.computeIfAbsent(key.courseCohortId(), course -> new ArrayList<>()).add(key.inferenceId().toString());
      }
    });
    announce(moved);
  }

  // Un aviso por curso y pasada (adenda §6.10). La organización la deduce el
  // adaptador del curso. Si falla, los prácticos ya vencidos siguen vencidos.
  private void announce(Map<UUID, List<String>> moved) {
    if (notices == null) {
      return;
    }
    moved.forEach((course, ids) -> {
      try {
        notices.gradingMovedToManual(null, course, ModelFunction.PRACTICAL_GRADER, ids.size(),
            ids.stream().sorted().collect(Collectors.joining(",")));
      } catch (RuntimeException failure) {
        LOG.warn("No se pudo avisar los prácticos pasados a manual [tipo={}]", failure.getClass().getSimpleName());
      }
    });
  }

  /** Borra salidas vencidas y marcas de idempotencia de más de un año. */
  @Scheduled(cron = "${llm.inference.practical.purge-cron:0 50 3 * * *}")
  public void purge() {
    int purged = operations.purge(clock.instant());
    if (purged > 0) {
      LOG.info("Salidas de inferencia purgadas por retención: {}", purged);
    }
  }

  // Una operación que falla no corta el ciclo: queda con su turno y se
  // reintenta.
  // La correlación guardada con la operación se propaga al proveedor.
  private void each(Iterable<InferenceKey> keys, Consumer<InferenceKey> step) {
    for (InferenceKey key : keys) {
      String previousRequestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
      String previousTraceparent = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
      try {
        operations.correlation(key).ifPresent(this::putCorrelation);
        // El modelo y la key son los de la organización del curso.
        rows.run(key.courseCohortId(), () -> step.accept(key));
      } catch (RuntimeException e) {
        LOG.warn("No se pudo avanzar la inferencia {}: {}", key.inferenceId(), e.getClass().getSimpleName());
      } finally {
        restore(TraceContext.REQUEST_ID_MDC_KEY, previousRequestId);
        restore(TraceContext.TRACEPARENT_MDC_KEY, previousTraceparent);
      }
    }
  }

  private void putCorrelation(InferenceCorrelation correlation) {
    if (correlation.requestId() != null) {
      MDC.put(TraceContext.REQUEST_ID_MDC_KEY, correlation.requestId());
    }
    if (correlation.traceparent() != null) {
      MDC.put(TraceContext.TRACEPARENT_MDC_KEY, correlation.traceparent());
    }
  }

  private static void restore(String key, String previous) {
    if (previous == null) {
      MDC.remove(key);
    } else {
      MDC.put(key, previous);
    }
  }

  /** @param execute ejecución
   * @param reconcile reconciliación
   * @param expiry vencimiento de la retención de política */
  record Steps(ExecuteInference execute, ReconcileInference reconcile, ExpireHeldInference expiry) { }

  /** @param size operaciones por ciclo
   * @param backoff espera antes de volver a mirar una operación */
  record Batch(int size, Duration backoff) { }
}
