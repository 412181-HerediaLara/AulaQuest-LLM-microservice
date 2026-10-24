package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationCandidateDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContentHash;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationCategory;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderVerdict;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter.Routing;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.FallbackModerationPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import jakarta.annotation.PreDestroy;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/** Caso de uso central de EP-08 (H03-01): candidato + contexto a veredicto con
 * severidad. Chequea idempotencia antes de gastar cuota y clasifica con el
 * Round Robin acotado a timeoutMs (H03-06). Un corte pasajero queda PENDING y
 * se encola (H-1); sin cuota (IA fuera de servicio) deciden los detectores
 * deterministas, como en un curso sin IA (excepción a H-1, contrato §3.3).
 * Clasificar corre fuera de toda transacción. */
@Service
public class ModerationCandidateDecisionService implements ModerationCandidateDecisionUseCase {

  /** Logger de la clase. */
  private static final Logger LOG =
      LoggerFactory.getLogger(ModerationCandidateDecisionService.class);
  /** Límite por defecto hacia notificaciones, en ms (contrato 1.2.0). */
  private static final long DEFAULT_TIMEOUT_MS = 800;
  /** Prioridad en la cola de la posible autolesión (MOD-H14). */
  private static final int SELF_HARM_PRIORITY = 1;

  /** Un hilo virtual por clasificación: el pool común de Java tiene núcleos - 1
   * hilos y, con llamadas HTTP bloqueantes, encolaría los candidatos hasta
   * vencer el límite (mismo arreglo que ModerationProviderResilience). */
  private final ExecutorService classifications = Executors.newVirtualThreadPerTaskExecutor();
  /** Decisiones append-only e idempotentes. */
  private final ModerationDecisionRepositoryPort repository;
  /** Cola de re-moderación para los PENDING. */
  private final ModerationRemoderationQueuePort remoderationQueue;
  /** Round Robin de proveedores. */
  private final RoundRobinModerationRouter router;
  /** Límite de la clasificación, en ms. */
  private final long timeoutMs;
  /** Transacción corta que envuelve guardar el PENDING y encolarlo. */
  private final TransactionOperations transaction;
  /** MOD-H14: respaldo sin IA; nunca aprueba. */
  private final FallbackModerationPort fallback;
  /** Verificación de si la cohorte opera en modo sin IA. */
  private CourseAiGuard guard;
  /** Métricas internas de moderación. */
  private ModerationMetricsService metrics;
  /** Avisa EXPIRED (revisión del docente) de una posible autolesión sin IA. */
  private ExpiredDecisionNotifier expired;

  /** @param repositoryParam decisiones append-only
   * @param queueParam cola de re-moderación
   * @param routerParam Round Robin de proveedores
   * @param timeoutMsParam límite de la clasificación, en ms
   * @param transactionParam transacción corta de guardar y encolar el PENDING
   * @param fallbackParam respaldo sin IA, solo si ningún proveedor respondió */
  @Autowired
  public ModerationCandidateDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      ModerationRemoderationQueuePort queueParam,
      RoundRobinModerationRouter routerParam,
      @Value("${llm.moderation.timeout-ms:800}") long timeoutMsParam,
      TransactionOperations transactionParam,
      FallbackModerationPort fallbackParam) {
    this.repository = repositoryParam;
    this.remoderationQueue = queueParam;
    this.router = routerParam;
    this.timeoutMs = Math.max(1, timeoutMsParam);
    this.transaction = transactionParam;
    this.fallback = fallbackParam;
  }

  /** Guarda de curso sin IA y métricas; sin ellas todo sigue igual.
   * @param guardParam verificación de curso con o sin IA
   * @param metricsParam métricas de moderación */
  @Autowired
  void setNoAiSupport(CourseAiGuard guardParam, ModerationMetricsService metricsParam) {
    this.guard = guardParam;
    this.metrics = metricsParam;
  }

  /** Setter como setNoAiSupport: el constructor ya está en el tope de PMD.
   * Sin publicador, la posible autolesión sin IA queda PENDING sin aviso.
   * @param publisherParam publicador de eventos de moderación */
  @Autowired
  void setExpiredNotices(ModerationEventPublisherPort publisherParam) {
    this.expired = new ExpiredDecisionNotifier(repository, publisherParam);
  }

  /** Sin transacción real (pruebas con puertos simulados).
   * @param repositoryParam decisiones append-only
   * @param queueParam cola de re-moderación
   * @param routerParam Round Robin de proveedores
   * @param timeoutMsParam límite de la clasificación, en ms
   * @param fallbackParam respaldo sin IA */
  public ModerationCandidateDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      ModerationRemoderationQueuePort queueParam,
      RoundRobinModerationRouter routerParam,
      long timeoutMsParam,
      FallbackModerationPort fallbackParam) {
    this(
        repositoryParam,
        queueParam,
        routerParam,
        timeoutMsParam,
        TransactionOperations.withoutTransaction(),
        fallbackParam);
  }

  /** @param repositoryParam decisiones append-only
   * @param queueParam cola de re-moderación
   * @param routerParam Round Robin de proveedores
   * @param fallbackParam respaldo sin IA
   * @param guardParam guarda de curso
   * @param metricsParam métricas */
  public ModerationCandidateDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      ModerationRemoderationQueuePort queueParam,
      RoundRobinModerationRouter routerParam,
      FallbackModerationPort fallbackParam,
      CourseAiGuard guardParam,
      ModerationMetricsService metricsParam) {
    this(
        repositoryParam,
        queueParam,
        routerParam,
        DEFAULT_TIMEOUT_MS,
        TransactionOperations.withoutTransaction(),
        fallbackParam);
    this.guard = guardParam;
    this.metrics = metricsParam;
  }

  /** Sin transacción real ni respaldo (pruebas con puertos simulados).
   * @param repositoryParam decisiones append-only
   * @param queueParam cola de re-moderación
   * @param routerParam Round Robin de proveedores
   * @param timeoutMsParam límite de la clasificación, en ms */
  public ModerationCandidateDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      ModerationRemoderationQueuePort queueParam,
      RoundRobinModerationRouter routerParam,
      long timeoutMsParam) {
    this(repositoryParam, queueParam, routerParam, timeoutMsParam, FallbackModerationPort.NONE);
  }

  /** Con el límite por defecto de 800 ms.
   * @param repositoryParam decisiones append-only
   * @param queueParam cola de re-moderación
   * @param routerParam Round Robin de proveedores */
  public ModerationCandidateDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      ModerationRemoderationQueuePort queueParam,
      RoundRobinModerationRouter routerParam) {
    this(repositoryParam, queueParam, routerParam, DEFAULT_TIMEOUT_MS);
  }

  /** No pensado para extensión.
   * @param command candidato, contexto y clave de idempotencia
   * @return la decisión nueva, o la vigente si la clave ya estaba decidida */
  @Override
  public ModerationDecision decideCandidate(ModerationDecisionCommand command) {
    String key = command.messageId();
    String loggedKey = LogSafe.value(key);

    Optional<ModerationDecision> existing = repository.findLatestByKey(key);
    boolean replaceLegacy = false;
    if (existing.isPresent()) {
      ModerationDecision previous = existing.get();
      rejectDifferentCandidate(previous, command);
      if (isLegacyBlock(previous)) {
        // Un BLOCK anterior a la severidad nunca se afloja sin una persona: se devuelve
        // bloqueado, con la severidad mínima que bloquea. No se reclasifica ni se guarda.
        LOG.info("BLOCK v1.1 conservado para idempotency_key='{}': MEDIA.", loggedKey);
        return previous.withSeverity(ModerationSeverity.MEDIA.name());
      }
      if (!isLegacyAllow(previous)) {
        LOG.debug("Decisión idempotente recuperada para idempotency_key='{}'", loggedKey);
        return previous;
      }
      replaceLegacy = true;
    }

    CourseAiMode courseMode = NoAiModeration.courseMode(guard, command.courseId());
    if (courseMode == CourseAiMode.UNKNOWN) {
      return degradeToPendingAndEnqueue(command, 0L, replaceLegacy, new Pending(0, null, "COURSE_AI_MODE_UNKNOWN"));
    }
    if (!courseMode.allowsAiSpend()) {
      // NO_AI y UNKNOWN deciden determinista (fail-safe), pero cada uno deja
      // su propio motivo de degradación para poder auditarlos por separado.
      return decideWithoutAi(command, 0L, replaceLegacy, false, courseMode);
    }

    long start = System.currentTimeMillis();
    Routing routing = classify(command, loggedKey);
    ProviderVerdict verdict = routing.verdict();
    long latency = System.currentTimeMillis() - start;
    if (verdict == null) {
      if (routing.outOfService() && fallback.active()) {
        LOG.warn("Moderación sin cuota para idempotency_key='{}': decide el determinista.",
            loggedKey);
        return decideWithoutAi(command, latency, replaceLegacy, true, null);
      }
      return decideWithoutProvider(command, latency, replaceLegacy, routing.diagnosticCode());
    }

    String provider = verdict.provider();
    ModerationDecision decision =
        ModerationDecision.verdict(
            key,
            provider,
            latency,
            ContentHash.sha256(command.candidate()),
            new ModerationDecision.Outcome(
                verdict.severity(), ModerationCategory.fromProvider(verdict.category())));
    LOG.info(
        "Candidato '{}' {} severidad={} provider={} latency={} ms",
        loggedKey, decision.getDecision(), decision.getSeverity(), provider, latency);
    return persist(decision, command, replaceLegacy);
  }

  /** Clasifica en un hilo virtual con un límite de tiempo. Al vencer cancela la
   * tarea (interrumpe el hilo) para no seguir gastando cuota del proveedor.
   * @param command candidato y contexto
   * @param loggedKey clave ya saneada para el log
   * @return el ruteo; si venció, falló o no se pudo lanzar, un corte pasajero
   *     (queda PENDING, nunca ALLOW) */
  private Routing classify(
      ModerationDecisionCommand command, String loggedKey) {
    Future<Routing> task;
    try {
      task =
          classifications.submit(
              ModerationExecutionContext.capture(() ->
                  AiCallScope.with(
                      AiCallAttribution.lenient(
                          AiCallDomain.MODERATION, command.courseId(), command.senderId()),
                      () -> router.route(toClassificationRequest(command))))::get);
    } catch (RejectedExecutionException e) {
      LOG.warn("Clasificador no disponible para idempotency_key='{}': PENDING.", loggedKey);
      return new Routing(null, false, "TECHNICAL_FAILURE");
    }
    try {
      Routing result = task.get(timeoutMs, TimeUnit.MILLISECONDS);
      if (Routing.UNANSWERED.equals(result)) {
        LOG.warn("Sin proveedor disponible para idempotency_key='{}': PENDING.", loggedKey);
      }
      return result;
    } catch (TimeoutException e) {
      task.cancel(true);
      LOG.warn(
          "Timeout de {} ms para idempotency_key='{}': PENDING (nunca ALLOW).",
          timeoutMs, loggedKey);
      return new Routing(null, false, "TIMEOUT");
    } catch (InterruptedException e) {
      task.cancel(true);
      Thread.currentThread().interrupt();
      LOG.warn("Clasificación interrumpida para idempotency_key='{}': PENDING.", loggedKey);
    } catch (ExecutionException e) {
      LOG.warn(
          "Falló el clasificador para idempotency_key='{}': PENDING (nunca ALLOW).",
          loggedKey, e.getCause().getClass().getSimpleName());
    }
    return Routing.UNANSWERED;
  }

  /** Persiste de forma idempotente, sin el texto (E-7). Si otro pedido ganó la
   * carrera con otro candidato, 422.
   * @param decision decisión a guardar
   * @param command comando con curso y rol
   * @param replaceLegacy true si reemplaza un ALLOW v1.1 sin severidad
   * @return la decisión vigente de la clave */
  private ModerationDecision persist(
      ModerationDecision decision, ModerationDecisionCommand command, boolean replaceLegacy) {
    ModerationDecision stored =
        replaceLegacy
            ? repository.replaceLatest(decision, command.courseId(), command.senderRole(), null)
            : repository.insertCandidate(decision, command.courseId(), command.senderId());
    rejectDifferentCandidate(stored, command);
    if (metrics != null && decision.getIncidentId() != null
        && decision.getIncidentId().equals(stored.getIncidentId())
        && stored.getDecision() == ModerationDecisionEnum.ALLOW
        && "deterministic".equals(stored.getClassifierUsed())) {
      if ("QUOTA_EXHAUSTED".equals(stored.getDegradationReason())) {
        metrics.recordUnverifiedOutage(command.courseId());
      } else {
        metrics.recordUnverifiedNoAi(command.courseId());
      }
    }
    return stored;
  }

  /** Un ALLOW v1.1 (sin severidad) no cumple el contrato 1.2.x, que la exige:
   * se vuelve a clasificar.
   * @param previous decisión vigente de la clave
   * @return true si es un ALLOW v1.1 */
  private static boolean isLegacyAllow(ModerationDecision previous) {
    return previous.getSeverity() == null
        && previous.getDecision() == ModerationDecisionEnum.ALLOW;
  }

  /** Un BLOCK v1.1 (sin severidad) nunca se reclasifica: reclasificar podría
   * aflojarlo a ALLOW sin que intervenga una persona.
   * @param previous decisión vigente de la clave
   * @return true si es un BLOCK v1.1 */
  private static boolean isLegacyBlock(ModerationDecision previous) {
    return previous.getSeverity() == null
        && previous.getDecision() == ModerationDecisionEnum.BLOCK;
  }

  /** Misma clave con otro candidato: no hereda el veredicto anterior. Sin
   * SHA-256 guardado (v1.1) no hay con qué comparar.
   * @param previous decisión vigente de la clave
   * @param command pedido actual */
  private void rejectDifferentCandidate(
      ModerationDecision previous, ModerationDecisionCommand command) {
    if (repository.originConflicts(command.messageId(), command.courseId(), command.senderId())) {
      throw new IdempotencyKeyReusedException();
    }
    String stored = previous.getContentHash();
    if (ContentHash.isSha256(stored) && !stored.equals(ContentHash.sha256(command.candidate()))) {
      throw new IdempotencyKeyReusedException();
    }
  }

  /** MOD-H14: sin proveedor, el respaldo bloquea lo claro; nunca ALLOW (H-1).
   * @param command candidato, contexto y clave de idempotencia
   * @param latency latencia hasta la degradación, en ms
   * @param replaceLegacy true si reemplaza un ALLOW v1.1 sin severidad
   * @param diagnostic safe technical cause
   * @return el BLOCK del respaldo o el PENDING vigente */
  private ModerationDecision decideWithoutProvider(
      ModerationDecisionCommand command, long latency, boolean replaceLegacy, String diagnostic) {
    return switch (fallback.evaluate(command.candidate())) {
      case THREAT -> persist(
          NoAiModeration.block(command, latency, ModerationSeverity.ALTA,
              ModerationCategory.THREAT, null),
          command, replaceLegacy);
      case INSULT -> persist(
          NoAiModeration.block(command, latency, ModerationSeverity.MEDIA,
              ModerationCategory.OFFENSIVE, null),
          command, replaceLegacy);
      case SELF_HARM -> degradeToPendingAndEnqueue(
          command, latency, replaceLegacy,
          new Pending(SELF_HARM_PRIORITY,
              fallback.alertsSelfHarm() ? ModerationCategory.SELF_HARM.name() : null, diagnostic));
      case NONE -> degradeToPendingAndEnqueue(
          command, latency, replaceLegacy, new Pending(0, null, diagnostic));
    };
  }

  /** @param command candidato, contexto y clave de idempotencia
   * @param latency latencia hasta decidir, en ms
   * @param replaceLegacy true si reemplaza un ALLOW v1.1 sin severidad
   * @param outage true si el curso tiene IA y faltó la cuota
   * @param mode modo resuelto, o {@code null}
   * @return decisión determinista */
  private ModerationDecision decideWithoutAi(
      ModerationDecisionCommand command, long latency, boolean replaceLegacy, boolean outage,
      CourseAiMode mode) {
    String reason = NoAiModeration.degradationReason(mode);
    return switch (fallback.evaluate(command.candidate())) {
      case THREAT -> persist(
          NoAiModeration.block(command, latency, ModerationSeverity.ALTA,
              ModerationCategory.THREAT, reason),
          command, replaceLegacy);
      case INSULT -> persist(
          NoAiModeration.block(command, latency, ModerationSeverity.MEDIA,
              ModerationCategory.OFFENSIVE, reason),
          command, replaceLegacy);
      case SELF_HARM -> pendingForTeacher(command, replaceLegacy, reason);
      case NONE -> persist(
          NoAiModeration.allow(command, outage, reason), command, replaceLegacy);
    };
  }

  /** Posible autolesión sin IA: nadie la va a re-moderar, así que el aviso
   * EXPIRED sale ya y chat la manda a revisión del docente (contrato §4.3).
   * @param command candidato, contexto y clave de idempotencia
   * @param replaceLegacy true si reemplaza un ALLOW v1.1 sin severidad
   * @param degradationReason motivo de degradación, o {@code null}
   * @return el PENDING vigente */
  private ModerationDecision pendingForTeacher(
      ModerationDecisionCommand command, boolean replaceLegacy, String degradationReason) {
    String category = fallback.alertsSelfHarm() ? ModerationCategory.SELF_HARM.name() : null;
    ModerationDecision pending = NoAiModeration.pending(command, category, degradationReason);
    return transaction.execute(
        txStatus -> {
          ModerationDecision persisted = persist(pending, command, replaceLegacy);
          // Solo quien insertó la fila avisa: un reintento no duplica el EXPIRED.
          if (expired != null && pending.getIncidentId().equals(persisted.getIncidentId())) {
            expired.notifyExpired(command.messageId());
          }
          return persisted;
        });
  }

  /** Prioridad en la cola y categoría que lleva el PENDING.
   * @param priority 0 normal; 1 posible autolesión
   * @param category categoría del PENDING, o {@code null} */
  private record Pending(int priority, String category, String diagnostic) { }

  /** H06-03: guarda el PENDING y lo encola si sigue PENDING (tx corta).
   * @param command candidato, contexto y clave de idempotencia
   * @param latency latencia hasta la degradación, en ms
   * @param replaceLegacy true si reemplaza un ALLOW v1.1 sin severidad
   * @param how prioridad en la cola y categoría del PENDING
   * @return el PENDING vigente */
  private ModerationDecision degradeToPendingAndEnqueue(
      ModerationDecisionCommand command,
      long latency,
      boolean replaceLegacy,
      Pending how) {
    String key = command.messageId();
    ModerationDecision base =
        ModerationDecision.pending(
            key,
            new ModerationDecision.ClassifierRun(
                ModerationReasonCode.ENGINE_UNAVAILABLE, "none", latency),
            ContentHash.sha256(command.candidate()),
            how.diagnostic() == null ? ModerationReasonCode.CONTEXTUAL_UNAVAILABLE : how.diagnostic());
    ModerationDecision pending = how.category() == null ? base : base.withCategory(how.category());
    return transaction.execute(
        txStatus -> {
          ModerationDecision persisted = persist(pending, command, replaceLegacy);
          if (persisted.getDecision() == ModerationDecisionEnum.PENDING) {
            RemoderationWorkItem item =
                new RemoderationWorkItem(
                    0L,
                    key,
                    new RemoderationWorkItem.Origin(command.courseId(), command.senderId()),
                    command.candidate(),
                    command.context(),
                    0);
            remoderationQueue.enqueue(item, how.priority());
          }
          return persisted;
        });
  }

  /** Candidato crudo y su contexto aparte: el etiquetado por posición lo hace
   * el adapter (ClassifierInput). Etiquetar acá duplicaba el contexto y hacía
   * que el mismo mensaje se clasificara distinto que desde la cola.
   * @param command candidato y contexto
   * @return solicitud de clasificación */
  private static ClassificationRequest toClassificationRequest(ModerationDecisionCommand command) {
    return new ClassificationRequest(
        command.candidate(), command.context(), command.courseId(), command.senderRole());
  }

  /** Corta las clasificaciones en curso al bajar el contexto. No pensado para
   * extensión. */
  @PreDestroy
  public void shutdown() {
    classifications.shutdownNow();
  }
}
