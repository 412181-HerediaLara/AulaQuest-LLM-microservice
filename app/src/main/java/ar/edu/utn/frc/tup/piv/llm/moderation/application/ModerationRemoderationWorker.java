package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContentHash;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionResolvedEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/** Worker de la cola de re-moderación (EP-08, H06): reclama PENDING,
 * re-clasifica, inserta la decisión final (supersedes_id) y emite
 * MODERATION_DECISION_RESOLVED. Reintenta con backoff acotado y, al agotar
 * los intentos, cierra con BLOCK por defecto ({@link
 * ModerationFailClosedResolver}) y marca FAILED. Alertas: ver el runbook. */
@Component
public class ModerationRemoderationWorker {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationRemoderationWorker.class);
  /** Primer intento de un trabajo: el único cuyo fallo se loguea como ERROR. */
  private static final int FIRST_ATTEMPT = 1;

  /** Cola de re-moderación. */
  private final ModerationRemoderationQueuePort queue;
  /** Decisiones append-only. */
  private final ModerationDecisionRepositoryPort decisionRepository;
  /** Publicador del veredicto diferido. */
  private final ModerationEventPublisherPort eventPublisher;
  /** Round Robin de proveedores y clasificador de severidad. */
  private final Classifiers classifiers;
  /** Lote, intentos y backoff de la cola. */
  private final QueueSettings settings;
  /** Trabajos que agotaron los reintentos. */
  private final Counter failedCounter;
  /** Transacción de la resolución (decisión final + outbox + DONE). */
  private final TransactionOperations transactions;
  /** Cierra con BLOCK por defecto al agotar los intentos. */
  private final ModerationFailClosedResolver failClosedResolver;
  /** Avisa una sola vez que no hay proveedores configurados. */
  private final AtomicBoolean noProvidersWarned = new AtomicBoolean();

  /** @param router Round Robin de proveedores
   * @param severity score o categoría a severidad */
  public record Classifiers(RoundRobinModerationRouter router, SeverityClassifier severity) { }

  /** @param queue cola de re-moderación
   * @param decisions decisiones append-only
   * @param transactions agrupa decisión final, evento y DONE */
  public record Storage(
      ModerationRemoderationQueuePort queue,
      ModerationDecisionRepositoryPort decisions,
      TransactionOperations transactions) { }

  /** @param batchSize trabajos por pasada
   * @param maxAttempts intentos antes de FAILED
   * @param retryDelayMillis primera espera entre intentos, en ms
   * @param maxRetryDelayMillis tope de la espera, en ms */
  public record QueueSettings(
      int batchSize, int maxAttempts, long retryDelayMillis, long maxRetryDelayMillis) {

    /** Acota valores inválidos: lote e intentos al menos 1, esperas >= 0. */
    public QueueSettings {
      batchSize = Math.max(1, batchSize);
      maxAttempts = Math.max(1, maxAttempts);
      retryDelayMillis = Math.max(0, retryDelayMillis);
      maxRetryDelayMillis = Math.max(retryDelayMillis, maxRetryDelayMillis);
    }
  }

  /** @param storageParam cola, decisiones y transacción
   * @param eventPublisherParam publicador del veredicto diferido
   * @param classifiersParam Round Robin y clasificador de severidad
   * @param settingsParam lote, intentos y backoff
   * @param meterRegistry registro de métricas
   * @param failClosedParam cierre BLOCK por defecto al agotar los intentos */
  public ModerationRemoderationWorker(
      Storage storageParam,
      ModerationEventPublisherPort eventPublisherParam,
      Classifiers classifiersParam,
      QueueSettings settingsParam,
      MeterRegistry meterRegistry,
      ModerationFailClosedResolver failClosedParam) {
    this.queue = storageParam.queue();
    this.decisionRepository = storageParam.decisions();
    this.transactions = storageParam.transactions();
    this.eventPublisher = eventPublisherParam;
    this.classifiers = classifiersParam;
    this.settings = settingsParam;
    this.failClosedResolver = failClosedParam;
    this.failedCounter =
        Counter.builder("llm.moderation.queue.failed")
            .description("Re-moderation jobs that ran out of retries or expired")
            .register(meterRegistry);
    Gauge.builder(
            "llm.moderation.queue.pending", queue, ModerationRemoderationQueuePort::pendingCount)
        .description("Re-moderation jobs waiting to be processed")
        .register(meterRegistry);
  }

  /** Espera antes del próximo intento: retryDelay x 2^attempts, con tope.
   * @param attempts intentos ya fallados
   * @return espera en ms */
  long backoffMillis(int attempts) {
    long delay = settings.retryDelayMillis();
    for (int i = 0; i < attempts && delay < settings.maxRetryDelayMillis(); i++) {
      delay *= 2;
    }
    return Math.min(delay, settings.maxRetryDelayMillis());
  }

  /** Reclama un lote de trabajos y los procesa. La primera pasada también
   * espera poll-delay: sin eso corre al arrancar el contexto y compite con
   * quien maneja la cola a mano (ModerationQueueRecoveryIT). Sin proveedores
   * configurados no reclama: no tiene con qué re-moderar y los trabajos esperan
   * al TTL, que los cierra fail-closed. No pensado para extensión. */
  @Scheduled(
      initialDelayString = "${llm.moderation.queue.poll-delay-ms:2000}",
      fixedDelayString = "${llm.moderation.queue.poll-delay-ms:2000}")
  public void processQueue() {
    if (classifiers.router().candidateCount() == 0) {
      if (noProvidersWarned.compareAndSet(false, true)) {
        LOG.warn("Re-moderación en espera: no hay proveedores de moderación configurados.");
      }
      return;
    }
    List<RemoderationWorkItem> batch = queue.claimNext(settings.batchSize());
    if (batch.isEmpty()) {
      return;
    }
    LOG.info("Re-moderación: tomados {} trabajos pendientes", batch.size());
    for (RemoderationWorkItem item : batch) {
      if (!resolveOrFail(item)) {
        handleFailure(item);
      }
    }
  }

  /** Un trabajo roto cuenta como intento y no frena al resto del lote. Solo el
   * tipo de error: el mensaje de la excepción puede traer el texto del alumno (E-7).
   * @param item trabajo reclamado
   * @return {@code true} si quedó resuelto, {@code false} si hay que reintentarlo */
  private boolean resolveOrFail(RemoderationWorkItem item) {
    try {
      return process(item);
    } catch (RuntimeException e) {
      // ERROR solo en el primer intento: un trabajo roto se reintenta hasta el TTL y
      // no debe inundar el log con ~288 errores iguales.
      if (item.attempts() <= FIRST_ATTEMPT) {
        LOG.error(
            "Re-moderación falló para message_id='{}': {}",
            LogSafe.value(item.messageId()), e.getClass().getSimpleName());
      } else {
        LOG.warn(
            "Re-moderación sigue fallando para message_id='{}' (intento {}): {}",
            LogSafe.value(item.messageId()), item.attempts(), e.getClass().getSimpleName());
      }
      return false;
    }
  }

  /** Idempotente: una clave que ya tiene decisión final no se re-modera.
   * @param item trabajo reclamado
   * @return {@code true} si quedó resuelto, {@code false} si hay que reintentar */
  private boolean process(RemoderationWorkItem item) {
    if (decisionRepository.findLatestByKey(item.messageId())
        .filter(d -> d.getDecision() != ModerationDecisionEnum.PENDING)
        .isPresent()) {
      queue.markDone(item.id());
      LOG.debug(
          "message_id='{}' ya tiene decisión final; no se re-modera.",
          LogSafe.value(item.messageId()));
      return true;
    }

    long start = System.currentTimeMillis();
    Optional<ClassificationResult> result =
        classifiers.router().classify(
            new ClassificationRequest(item.candidate(), item.context(), item.courseId(), null));
    if (result.isEmpty()) {
      return false;
    }

    long latency = Math.max(1, System.currentTimeMillis() - start);
    ClassificationResult classification = result.get();
    String provider = classification.provider();
    ModerationDecision finalDecision =
        ModerationDecision.verdict(
            item.messageId(),
            provider,
            latency,
            ContentHash.sha256(item.candidate()),
            classifiers.severity().severity(classification));

    // Decisión final, evento (outbox) y DONE en una transacción: si el
    // proceso muere en el medio, el lease devuelve el trabajo sin perder
    // el veredicto diferido.
    ModerationDecision saved = transactions.execute(status -> resolve(item, finalDecision));
    LOG.info(
        "Re-moderado message_id='{}' -> {} {} (provider={})",
        LogSafe.value(item.messageId()), saved.getDecision(), saved.getSeverity(), provider);
    return true;
  }

  /** Append-only: fila nueva que apunta al PENDING original (supersedes_id).
   * @param item trabajo reclamado
   * @param finalDecision veredicto final
   * @return la decisión guardada */
  private ModerationDecision resolve(RemoderationWorkItem item, ModerationDecision finalDecision) {
    ModerationDecision saved =
        decisionRepository.insertSuperseding(
            item.messageId(), finalDecision, item.courseId(), null, null);
    // Si otro worker ganó la carrera, la fila es la suya y él ya emitió el evento.
    if (finalDecision.getIncidentId().equals(saved.getIncidentId())) {
      eventPublisher.publishDecisionResolved(
          new ModerationDecisionResolvedEvent(
              item.messageId(),
              saved.getDecision().name(),
              saved.getSeverity(),
              saved.getIncidentId(),
              null));
    }
    queue.markDone(item.id());
    return saved;
  }

  /** Difiere el reintento con backoff acotado, o cierra el mensaje con BLOCK por
   * defecto si se agotaron los intentos. El intento en curso ya viene contado
   * ({@code claimNext}). Un fallo de la base acá no corta el lote: el trabajo
   * vuelve solo cuando vence su lease.
   * @param item trabajo sin proveedor disponible */
  private void handleFailure(RemoderationWorkItem item) {
    try {
      if (item.attempts() >= settings.maxAttempts()) {
        failClosed(item);
      } else {
        long delay = backoffMillis(Math.max(0, item.attempts() - 1));
        queue.scheduleRetry(item.id(), delay);
        LOG.warn(
            "Re-moderación difiere reintento para message_id='{}' (intento {}, en {} ms)",
            LogSafe.value(item.messageId()), item.attempts(), delay);
      }
    } catch (RuntimeException e) {
      LOG.error(
          "No se pudo registrar el fallo de re-moderación de message_id='{}': {}",
          LogSafe.value(item.messageId()), e.getClass().getSimpleName());
    }
  }

  /** BLOCK por defecto y FAILED en una sola transacción. Si el mensaje ya tenía
   * veredicto (docente u otro worker), no hubo fallo: el trabajo se cierra DONE
   * y no suma a la métrica de FAILED.
   * @param item trabajo que agotó los intentos */
  private void failClosed(RemoderationWorkItem item) {
    Boolean closed =
        transactions.execute(
            status -> {
              boolean blocked = failClosedResolver.resolve(item);
              if (blocked) {
                queue.markFailed(item.id());
              } else {
                queue.markDone(item.id());
              }
              return blocked;
            });
    if (Boolean.TRUE.equals(closed)) {
      failedCounter.increment();
      LOG.error(
          "Re-moderación FAILED tras {} intentos para message_id='{}': BLOCK por defecto",
          item.attempts(), LogSafe.value(item.messageId()));
    }
  }
}
