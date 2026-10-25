package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContentHash;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.FallbackVerdict;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationCategory;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionResolvedEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderVerdict;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.FallbackModerationPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/** Worker de la cola de re-moderación (EP-08, H06-01/02/04): reclama PENDING,
 * re-clasifica, inserta la decisión final con supersedes_id y emite
 * MODERATION_DECISION_RESOLVED. Reintenta con backoff exponencial; al agotar
 * decide el determinista y solo lo que no resuelve queda FAILED. Métricas:
 * llm.moderation.queue.pending y .failed (alertas en docs de EP-08). */
@Component
public class ModerationRemoderationWorker {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationRemoderationWorker.class);
  /** Valor de classifier_used para las decisiones deterministas. */
  private static final String DETERMINISTIC = "deterministic";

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
  /** Avisa a chat cuando un candidato agota los reintentos. */
  private final ExpiredDecisionNotifier expiredNotifier;
  /** Avisa una sola vez que no hay proveedores configurados. */
  private final AtomicBoolean noProvidersWarned = new AtomicBoolean();
  /** Registro de métricas para contador interno sin IA. */
  private final MeterRegistry meters;
  /** Verificación de curso sin IA. */
  private CourseAiGuard guard;
  /** Respaldo determinista sin IA. */
  private FallbackModerationPort fallback;

  /** @param router Round Robin de proveedores; ya devuelve la severidad aplicada */
  public record Classifiers(RoundRobinModerationRouter router) { }

  /** @param queue cola de re-moderación
   * @param decisions decisiones append-only
   * @param transactions agrupa decisión final, evento y DONE */
  public record Storage(
      ModerationRemoderationQueuePort queue,
      ModerationDecisionRepositoryPort decisions,
      TransactionOperations transactions) { }

  /** @param batchSize trabajos por pasada
   * @param maxAttempts intentos con IA antes de que decida el determinista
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
   * @param meterRegistry registro de métricas */
  @Autowired
  public ModerationRemoderationWorker(
      Storage storageParam,
      ModerationEventPublisherPort eventPublisherParam,
      Classifiers classifiersParam,
      QueueSettings settingsParam,
      MeterRegistry meterRegistry) {
    this.queue = storageParam.queue();
    this.decisionRepository = storageParam.decisions();
    this.transactions = storageParam.transactions();
    this.eventPublisher = eventPublisherParam;
    this.expiredNotifier = new ExpiredDecisionNotifier(decisionRepository, eventPublisherParam);
    this.classifiers = classifiersParam;
    this.settings = settingsParam;
    this.meters = meterRegistry;
    this.failedCounter =
        Counter.builder("llm.moderation.queue.failed")
            .description("Re-moderation jobs that ran out of retries")
            .register(meterRegistry);
    Gauge.builder(
            "llm.moderation.queue.pending", queue, ModerationRemoderationQueuePort::pendingCount)
        .description("Re-moderation jobs waiting to be processed")
        .register(meterRegistry);
  }

  /** Curso sin IA: guarda y detectores deterministas; sin ellos el worker no cambia.
   * @param guardParam verificación de curso con o sin IA
   * @param fallbackParam evaluación determinista sin IA */
  @Autowired
  void setNoAiSupport(CourseAiGuard guardParam, FallbackModerationPort fallbackParam) {
    this.guard = guardParam;
    this.fallback = fallbackParam;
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
   * configurados no reclama: no tiene con qué re-moderar y los trabajos
   * esperan al TTL. No pensado para extensión. */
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
      LOG.error(
          "Re-moderación falló para message_id='{}': {}",
          LogSafe.value(item.messageId()), e.getClass().getSimpleName());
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

    if (isCourseWithoutAi(item.courseId())) {
      return processWithoutAi(item);
    }

    long start = System.currentTimeMillis();
    Optional<ProviderVerdict> result =
        AiCallScope.with(
            AiCallAttribution.lenient(AiCallDomain.MODERATION, item.courseId(), item.senderId()),
            () ->
                classifiers.router().classify(
                    new ClassificationRequest(item.candidate(), item.context(), item.courseId(), null)));
    if (result.isEmpty()) {
      return false;
    }

    long latency = Math.max(1, System.currentTimeMillis() - start);
    ProviderVerdict verdict = result.get();
    String provider = verdict.provider();
    ModerationDecision finalDecision =
        ModerationDecision.verdict(
            item.messageId(),
            provider,
            latency,
            ContentHash.sha256(item.candidate()),
            new ModerationDecision.Outcome(
                verdict.severity(), ModerationCategory.fromProvider(verdict.category())));

    // Decisión final, evento (outbox) y DONE en una transacción: si el
    // proceso muere en el medio, el lease devuelve el trabajo sin perder
    // el veredicto diferido.
    ModerationDecision saved = transactions.execute(status -> resolve(item, finalDecision));
    LOG.info(
        "Re-moderado message_id='{}' -> {} {} (provider={})",
        LogSafe.value(item.messageId()), saved.getDecision(), saved.getSeverity(), provider);
    return true;
  }

  /** FR-062: con curso sin IA, la re-moderación no llama a ningún modelo LLM:
   * decide el determinista y SELF_HARM va al docente (FAILED + EXPIRED).
   * @param item trabajo reclamado
   * @return {@code true} si quedó resuelto y sale de la cola */
  private boolean processWithoutAi(RemoderationWorkItem item) {
    FallbackVerdict verdict = fallback != null ? fallback.evaluate(item.candidate()) : FallbackVerdict.NONE;
    if (verdict == FallbackVerdict.SELF_HARM) {
      expireForTeacher(item);
      LOG.info(
          "Re-moderación sin IA message_id='{}': SELF_HARM al docente (EXPIRED)",
          LogSafe.value(item.messageId()));
      return true;
    }
    resolveDeterministically(item, verdict, false);
    return true;
  }

  /** THREAT/INSULT resuelven en BLOCK determinista (ALTA/MEDIA) y NONE en ALLOW
   * determinista (BAJA) con su métrica interna (curso sin IA o IA ausente).
   * @param item trabajo reclamado
   * @param verdict lo que dijeron los detectores (SELF_HARM nunca llega acá)
   * @param outage true si el curso tiene IA y se agotaron los reintentos */
  private void resolveDeterministically(RemoderationWorkItem item, FallbackVerdict verdict, boolean outage) {
    ModerationDecision finalDecision = switch (verdict) {
      case THREAT -> ModerationDecision.verdict(
          item.messageId(),
          DETERMINISTIC,
          1L,
          ContentHash.sha256(item.candidate()),
          new ModerationDecision.Outcome(ModerationSeverity.ALTA, ModerationCategory.THREAT));
      case HATE -> ModerationDecision.verdict(
          item.messageId(),
          DETERMINISTIC,
          1L,
          ContentHash.sha256(item.candidate()),
          new ModerationDecision.Outcome(ModerationSeverity.ALTA, ModerationCategory.OFFENSIVE));
      case INSULT -> ModerationDecision.verdict(
          item.messageId(),
          DETERMINISTIC,
          1L,
          ContentHash.sha256(item.candidate()),
          new ModerationDecision.Outcome(ModerationSeverity.MEDIA, ModerationCategory.OFFENSIVE));
      // La posible autolesión nunca se publica: va al docente antes de llegar acá.
      case SELF_HARM -> throw new IllegalArgumentException("SELF_HARM no se resuelve con el determinista");
      case NONE -> {
        if (outage) {
          ModerationMetricsService.recordUnverifiedOutage(meters, item.courseId());
        } else {
          ModerationMetricsService.recordUnverifiedNoAi(meters, item.courseId());
        }
        yield ModerationDecision.verdict(
            item.messageId(),
            DETERMINISTIC,
            1L,
            ContentHash.sha256(item.candidate()),
            new ModerationDecision.Outcome(ModerationSeverity.BAJA, null));
      }
    };

    ModerationDecision saved = transactions.execute(status -> resolve(item, finalDecision));
    LOG.info(
        "Re-moderado sin IA message_id='{}' -> {} {} (provider=" + DETERMINISTIC + ")",
        LogSafe.value(item.messageId()), saved.getDecision(), saved.getSeverity());
  }

  /** FAILED y EXPIRED en una transacción: sin el aviso, chat retendría el
   * mensaje para siempre; con él lo manda a revisión del docente. Cuenta en
   * llm.moderation.queue.failed, venga de donde venga.
   * @param item trabajo que nadie va a resolver */
  private void expireForTeacher(RemoderationWorkItem item) {
    transactions.executeWithoutResult(
        status -> {
          queue.markFailed(item.id());
          expiredNotifier.notifyExpired(item.messageId());
        });
    failedCounter.increment();
  }

  /** Determina si el curso opera en modo sin IA.
   * @param courseId identificador de la cohorte
   * @return {@code true} si la cohorte opera en modo sin IA */
  private boolean isCourseWithoutAi(String courseId) {
    if (guard == null || courseId == null || courseId.isBlank()) {
      return false;
    }
    try {
      return !guard.allows(UUID.fromString(courseId.trim()));
    } catch (IllegalArgumentException e) {
      return false;
    }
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
              ModerationSeverity.toWire(saved.getSeverity()),
              saved.getCategory(),
              saved.getIncidentId(),
              null));
    }
    queue.markDone(item.id());
    return saved;
  }

  /** Difiere el reintento con backoff; agotados, ver {@link #exhausted}. Un
   * fallo de la base acá no corta el lote: el trabajo vuelve solo cuando vence
   * su lease.
   * @param item trabajo sin proveedor disponible */
  private void handleFailure(RemoderationWorkItem item) {
    try {
      if (item.attempts() + 1 >= settings.maxAttempts()) {
        exhausted(item);
      } else {
        long delay = backoffMillis(item.attempts());
        queue.scheduleRetry(item.id(), delay);
        LOG.warn(
            "Re-moderación difiere reintento para message_id='{}' (intento {}, en {} ms)",
            LogSafe.value(item.messageId()), item.attempts() + 1, delay);
      }
    } catch (RuntimeException e) {
      LOG.error(
          "No se pudo registrar el fallo de re-moderación de message_id='{}': {}",
          LogSafe.value(item.messageId()), e.getClass().getSimpleName());
    }
  }

  /** Reintentos agotados (3A): decide el determinista; lo que no resuelve
   * (SELF_HARM) o con los detectores apagados, FAILED con EXPIRED.
   * @param item trabajo que agotó los reintentos */
  private void exhausted(RemoderationWorkItem item) {
    // Apagados, su NONE no prueba nada: nunca se publica sin IA.
    if (fallback == null || !fallback.active()) {
      expireAfterRetries(item);
      return;
    }
    FallbackVerdict verdict = fallback.evaluate(item.candidate());
    if (verdict == FallbackVerdict.SELF_HARM) {
      expireAfterRetries(item);
    } else {
      resolveDeterministically(item, verdict, true);
    }
  }

  private void expireAfterRetries(RemoderationWorkItem item) {
    expireForTeacher(item);
    LOG.error(
        "Re-moderación FAILED tras {} intentos para message_id='{}'",
        settings.maxAttempts(), LogSafe.value(item.messageId()));
  }
}
