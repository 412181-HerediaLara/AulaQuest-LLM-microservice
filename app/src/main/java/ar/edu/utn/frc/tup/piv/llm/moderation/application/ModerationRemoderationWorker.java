package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.application.service.RowOrganizationScope;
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
import java.util.UUID;
import java.util.List;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import org.slf4j.MDC;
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

  /** Explicit internal quota exhaustion, distinct from technical retries. */
  private static final String QUOTA_EXHAUSTED = "QUOTA_EXHAUSTED";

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

  /** @param router Round Robin de proveedores; ya devuelve la severidad aplicada
   * @param rows organización del curso de cada trabajo, o {@code null} en fixtures */
  public record Classifiers(RoundRobinModerationRouter router, RowOrganizationScope rows) {
    /** Sin organización por trabajo (fixtures).
     * @param routerParam Round Robin de proveedores */
    public Classifiers(RoundRobinModerationRouter routerParam) {
      this(routerParam, null);
    }

    // Corre en el scheduler, sin request: el trabajo se clasifica con los
    // clasificadores y las keys de la organización de su curso. Si el curso
    // no tiene dueño conocido, rigen solo los gratuitos del respaldo (P1).
    boolean inCourseOrganization(String courseId, java.util.function.Supplier<Boolean> work) {
      UUID course = courseOf(courseId);
      if (rows == null || rows.organizationOf(null, course).isEmpty()) {
        return work.get();
      }
      return rows.call(null, course, work);
    }

    private static UUID courseOf(String courseId) {
      try {
        return courseId == null ? null : UUID.fromString(courseId.trim());
      } catch (IllegalArgumentException notAUuid) {
        return null;
      }
    }
  }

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
    List<RemoderationWorkItem> failed = new java.util.ArrayList<>();
    int processed = 0;
    while (processed < settings.batchSize()) {
      List<RemoderationWorkItem> batch = queue.claimNext(1);
      if (batch.isEmpty()) {
        break;
      }
      for (RemoderationWorkItem item : batch) {
        if (!resolveOrFail(item)) {
          failed.add(item);
        }
        processed++;
      }
    }
    failed.forEach(this::retryWithCorrelation);
  }

  private void retryWithCorrelation(RemoderationWorkItem item) {
    java.util.Map<String, String> previous = MDC.getCopyOfContextMap();
    try {
      restoreCorrelation(item);
      handleFailure(item);
    } finally {
      TraceContext.restoreMdc(previous);
    }
  }

  /** Un trabajo roto cuenta como intento y no frena al resto del lote. Solo el
   * tipo de error: el mensaje de la excepción puede traer el texto del alumno (E-7).
   * @param item trabajo reclamado
   * @return {@code true} si quedó resuelto, {@code false} si hay que reintentarlo */
  private boolean resolveOrFail(RemoderationWorkItem item) {
    java.util.Map<String, String> previous = MDC.getCopyOfContextMap();
    try {
      restoreCorrelation(item);
      return classifiers.inCourseOrganization(item.courseId(), () -> ProviderCostScope.with(null, () -> process(item)));
    } catch (RuntimeException e) {
      LOG.error(
          "Re-moderación falló para message_id='{}': {}",
          LogSafe.value(item.messageId()), e.getClass().getSimpleName());
      return false;
    } finally {
      TraceContext.restoreMdc(previous);
    }
  }

  private static void restoreCorrelation(RemoderationWorkItem item) {
    String requestId = item.claim().requestId();
    String trace = item.claim().traceparent();
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY,
        TraceContext.isValidRequestId(requestId) ? requestId : "moderation-" + item.id());
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY,
        TraceContext.isValidTraceparent(trace) ? trace : TraceContext.newRoot());
    if (item.courseId() != null) {
      MDC.put(TraceContext.COURSE_COHORT_ID_MDC_KEY, item.courseId());
    }
  }

  private boolean owns(RemoderationWorkItem item) {
    return item.claim().token() == null || queue.lockClaim(item);
  }

  /** Idempotente: una clave que ya tiene decisión final no se re-modera.
   * @param item trabajo reclamado
   * @return {@code true} si quedó resuelto, {@code false} si hay que reintentar */
  private boolean process(RemoderationWorkItem item) {
    if (!Boolean.TRUE.equals(transactions.execute(status -> owns(item)))) {
      return true;
    }
    if (item.claim().token() != null && item.attempts() > settings.maxAttempts()) {
      expireForTeacher(item);
      return true;
    }
    if (decisionRepository.findLatestByKey(item.messageId())
        .filter(d -> d.getDecision() != ModerationDecisionEnum.PENDING)
        .isPresent()) {
      transactions.executeWithoutResult(status -> {
        if (owns(item)) {
          queue.markDone(item.id());
        }
      });
      LOG.debug(
          "message_id='{}' ya tiene decisión final; no se re-modera.",
          LogSafe.value(item.messageId()));
      return true;
    }

    CourseAiMode mode = NoAiModeration.courseMode(guard, item.courseId());
    if (mode == CourseAiMode.UNKNOWN) {
      return false;
    }
    if (mode == CourseAiMode.NO_AI) {
      return processWithoutAi(item);
    }
    return processWithAi(item);
  }

  private boolean processWithAi(RemoderationWorkItem item) {
    long start = System.currentTimeMillis();
    RoundRobinModerationRouter.Routing routing =
        AiCallScope.with(
            AiCallAttribution.lenient(AiCallDomain.MODERATION, item.courseId(), item.senderId()),
            () ->
                classifiers.router().route(
                    new ClassificationRequest(item.candidate(), item.context(), item.courseId(), null)));
    if (routing.outOfService() && fallback != null && fallback.active()) {
      FallbackVerdict deterministic = fallback.evaluate(item.candidate());
      if (deterministic == FallbackVerdict.SELF_HARM) {
        expireForTeacher(item, QUOTA_EXHAUSTED);
      } else {
        resolveDeterministically(item, deterministic, "QUOTA_EXHAUSTED");
      }
      return true;
    }
    if (routing.verdict() == null) {
      transactions.executeWithoutResult(status -> {
        if (owns(item)) {
          queue.recordDiagnostic(item.id(), routing.diagnosticCode());
        }
      });
      return false;
    }

    long latency = Math.max(1, System.currentTimeMillis() - start);
    ProviderVerdict verdict = routing.verdict();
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
    if (fallback == null || !fallback.active() || verdict == FallbackVerdict.SELF_HARM) {
      expireForTeacher(item, "NO_AI");
      LOG.info(
          "Re-moderación sin IA message_id='{}': SELF_HARM al docente (EXPIRED)",
          LogSafe.value(item.messageId()));
      return true;
    }
    resolveDeterministically(item, verdict, "NO_AI");
    return true;
  }

  /** THREAT/INSULT resuelven en BLOCK determinista (ALTA/MEDIA) y NONE en ALLOW
   * determinista (BAJA) con su métrica interna (curso sin IA o IA ausente).
   * @param item trabajo reclamado
   * @param verdict lo que dijeron los detectores (SELF_HARM nunca llega acá)
   * @param diagnostic explicit cause of deterministic classification */
  private void resolveDeterministically(RemoderationWorkItem item, FallbackVerdict verdict, String diagnostic) {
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
      // La posible autolesión nunca se publica: va al docente antes de llegar
      // acá.
      case SELF_HARM -> throw new IllegalArgumentException("SELF_HARM no se resuelve con el determinista");
      case NONE -> {
        yield ModerationDecision.verdict(
            item.messageId(),
            DETERMINISTIC,
            1L,
            ContentHash.sha256(item.candidate()),
            new ModerationDecision.Outcome(ModerationSeverity.BAJA, null));
      }
    };

    ModerationDecision diagnosed = finalDecision.withDegradationReason(diagnostic);
    ModerationDecision saved = transactions.execute(status -> {
      ModerationDecision stored = resolve(item, diagnosed);
      if (verdict == FallbackVerdict.NONE && diagnosed.getIncidentId().equals(stored.getIncidentId())) {
        if (QUOTA_EXHAUSTED.equals(diagnostic)) {
          ModerationMetricsService.recordUnverifiedOutage(meters, item.courseId());
        } else {
          ModerationMetricsService.recordUnverifiedNoAi(meters, item.courseId());
        }
      }
      return stored;
    });
    LOG.info(
        "Re-moderado sin IA message_id='{}' -> {} {} (provider=" + DETERMINISTIC + ")",
        LogSafe.value(item.messageId()), saved.getDecision(), saved.getSeverity());
  }

  /** FAILED y EXPIRED en una transacción: sin el aviso, chat retendría el
   * mensaje para siempre; con él lo manda a revisión del docente. Cuenta en
   * llm.moderation.queue.failed, venga de donde venga.
   * @param item trabajo que nadie va a resolver */
  private void expireForTeacher(RemoderationWorkItem item) {
    expireForTeacher(item, "RETRIES_EXHAUSTED");
  }

  private void expireForTeacher(RemoderationWorkItem item, String diagnostic) {
    Boolean expired = transactions.execute(status -> {
      if (!owns(item)) {
        return false;
      }
      queue.markFailed(item.id());
      expiredNotifier.notifyExpired(item.messageId(), diagnostic);
      return true;
    });
    if (Boolean.TRUE.equals(expired)) {
      failedCounter.increment();
    }
  }

  /** Append-only: fila nueva que apunta al PENDING original (supersedes_id).
   * @param item trabajo reclamado
   * @param finalDecision veredicto final
   * @return la decisión guardada */
  private ModerationDecision resolve(RemoderationWorkItem item, ModerationDecision finalDecision) {
    if (!owns(item)) {
      throw new IllegalStateException("Moderation claim is no longer owned");
    }
    ModerationDecision saved =
        decisionRepository.insertSuperseding(
            item.messageId(), finalDecision, item.courseId(), null, null);
    // Si otro worker ganó la carrera, la fila es la suya y él ya emitió el
    // evento.
    if (finalDecision.getIncidentId().equals(saved.getIncidentId())) {
      eventPublisher.publishDecisionResolved(
          new ModerationDecisionResolvedEvent(
              item.messageId(),
              saved.getDecision().name(),
              ModerationSeverity.toWire(saved.getSeverity()),
              saved.getCategory(),
              saved.getIncidentId(),
              null).withDiagnostic(saved.getDegradationReason()));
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
      if ((item.claim().token() == null ? item.attempts() + 1 : item.attempts()) >= settings.maxAttempts()) {
        exhausted(item);
      } else {
        long delay = backoffMillis(item.claim().token() == null ? item.attempts() : Math.max(0, item.attempts() - 1));
        transactions.executeWithoutResult(status -> {
          if (owns(item)) {
            queue.scheduleRetry(item.id(), delay);
          }
        });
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
    } else if (verdict == FallbackVerdict.THREAT || verdict == FallbackVerdict.HATE
        || verdict == FallbackVerdict.INSULT) {
      resolveDeterministically(item, verdict, "RETRIES_EXHAUSTED");
    } else {
      expireAfterRetries(item);
    }
  }

  private void expireAfterRetries(RemoderationWorkItem item) {
    expireForTeacher(item);
    LOG.error(
        "Re-moderación FAILED tras {} intentos para message_id='{}'",
        settings.maxAttempts(), LogSafe.value(item.messageId()));
  }
}
