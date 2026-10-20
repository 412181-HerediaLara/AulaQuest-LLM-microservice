package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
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
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.FallbackModerationPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import jakarta.annotation.PreDestroy;
import java.util.Optional;
import java.util.UUID;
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
 * severidad. Chequea idempotencia antes de gastar cuota, clasifica con el Round
 * Robin y acota la llamada a timeoutMs (H03-06); si vence o no hay proveedor
 * queda PENDING y se encola, nunca ALLOW (H-1). La clasificación corre fuera
 * de toda transacción: solo guardar el PENDING y encolarlo es atómico, así no
 * se retiene una conexión de la base mientras se espera al proveedor. */
@Service
public class ModerationCandidateDecisionService implements ModerationCandidateDecisionUseCase {

  /** Logger de la clase. */
  private static final Logger LOG =
      LoggerFactory.getLogger(ModerationCandidateDecisionService.class);
  /** Límite por defecto hacia notificaciones, en ms (contrato 1.2.0). */
  private static final long DEFAULT_TIMEOUT_MS = 800;
  /** classifier_used de los BLOCK del respaldo sin IA (texto opaco, contrato §3.3). */
  private static final String FALLBACK_CLASSIFIER = "deterministic";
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
  private final CourseAiGuard guard;
  /** Métricas internas de moderación. */
  private final ModerationMetricsService metrics;

  /** @param repositoryParam decisiones append-only
   * @param queueParam cola de re-moderación
   * @param routerParam Round Robin de proveedores
   * @param timeoutMsParam límite de la clasificación, en ms
   * @param transactionParam transacción corta de guardar y encolar el PENDING
   * @param fallbackParam respaldo sin IA, solo si ningún proveedor respondió
   * @param guardParam verificación de curso con o sin IA
   * @param metricsParam métricas de moderación */
  @Autowired
  public ModerationCandidateDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      ModerationRemoderationQueuePort queueParam,
      RoundRobinModerationRouter routerParam,
      @Value("${llm.moderation.timeout-ms:800}") long timeoutMsParam,
      TransactionOperations transactionParam,
      FallbackModerationPort fallbackParam,
      CourseAiGuard guardParam,
      ModerationMetricsService metricsParam) {
    this.repository = repositoryParam;
    this.remoderationQueue = queueParam;
    this.router = routerParam;
    this.timeoutMs = Math.max(1, timeoutMsParam);
    this.transaction = transactionParam;
    this.fallback = fallbackParam;
    this.guard = guardParam;
    this.metrics = metricsParam;
  }

  /** Sin guard ni métricas de curso sin IA (compatibilidad con sobrecargas existentes).
   * @param repositoryParam decisiones append-only
   * @param queueParam cola de re-moderación
   * @param routerParam Round Robin de proveedores
   * @param timeoutMsParam límite de la clasificación, en ms
   * @param transactionParam transacción corta de guardar y encolar el PENDING
   * @param fallbackParam respaldo sin IA, solo si ningún proveedor respondió */
  public ModerationCandidateDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      ModerationRemoderationQueuePort queueParam,
      RoundRobinModerationRouter routerParam,
      long timeoutMsParam,
      TransactionOperations transactionParam,
      FallbackModerationPort fallbackParam) {
    this(
        repositoryParam,
        queueParam,
        routerParam,
        timeoutMsParam,
        transactionParam,
        fallbackParam,
        null,
        null);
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

  /** Sobrecarga para pruebas de curso sin IA.
   * @param repositoryParam decisiones append-only
   * @param queueParam cola de re-moderación
   * @param routerParam Round Robin de proveedores
   * @param fallbackParam respaldo sin IA
   * @param guardParam verificación de curso con o sin IA
   * @param metricsParam métricas de moderación */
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
        fallbackParam,
        guardParam,
        metricsParam);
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
      if (isLegacyBlock(previous)) {
        // Un BLOCK anterior a la severidad nunca se afloja sin una persona: se devuelve
        // bloqueado, con la severidad mínima que bloquea. No se reclasifica ni se guarda.
        LOG.info("BLOCK v1.1 conservado para idempotency_key='{}': MEDIA.", loggedKey);
        return previous.withSeverity(ModerationSeverity.MEDIA.name());
      }
      if (!isLegacyAllow(previous)) {
        rejectDifferentCandidate(previous, command);
        LOG.debug("Decisión idempotente recuperada para idempotency_key='{}'", loggedKey);
        return previous;
      }
      replaceLegacy = true;
    }

    if (isCourseWithoutAi(command.courseId())) {
      return decideWithoutAi(command, replaceLegacy);
    }

    long start = System.currentTimeMillis();
    Optional<ProviderVerdict> result = classify(command, loggedKey);
    if (result.isEmpty()) {
      return decideWithoutProvider(command, System.currentTimeMillis() - start, replaceLegacy);
    }

    ProviderVerdict verdict = result.get();
    long latency = System.currentTimeMillis() - start;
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
   * @return el resultado, o vacío si no hay proveedor, venció, falló o no se
   *     pudo lanzar (en esos casos queda PENDING, nunca ALLOW) */
  private Optional<ProviderVerdict> classify(
      ModerationDecisionCommand command, String loggedKey) {
    Future<Optional<ProviderVerdict>> task;
    try {
      task =
          classifications.submit(
              () ->
                  AiCallScope.with(
                      AiCallAttribution.lenient(
                          AiCallDomain.MODERATION, command.courseId(), command.senderId()),
                      () -> router.classify(toClassificationRequest(command))));
    } catch (RejectedExecutionException e) {
      LOG.warn("Clasificador no disponible para idempotency_key='{}': PENDING.", loggedKey);
      return Optional.empty();
    }
    try {
      Optional<ProviderVerdict> result = task.get(timeoutMs, TimeUnit.MILLISECONDS);
      if (result.isEmpty()) {
        LOG.warn("Sin proveedor disponible para idempotency_key='{}': PENDING.", loggedKey);
      }
      return result;
    } catch (TimeoutException e) {
      task.cancel(true);
      LOG.warn(
          "Timeout de {} ms para idempotency_key='{}': PENDING (nunca ALLOW).",
          timeoutMs, loggedKey);
    } catch (InterruptedException e) {
      task.cancel(true);
      Thread.currentThread().interrupt();
      LOG.warn("Clasificación interrumpida para idempotency_key='{}': PENDING.", loggedKey);
    } catch (ExecutionException e) {
      LOG.warn(
          "Falló el clasificador para idempotency_key='{}': PENDING (nunca ALLOW).",
          loggedKey, e.getCause());
    }
    return Optional.empty();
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
            : repository.insertIfAbsent(decision, command.courseId(), command.senderRole(), null);
    rejectDifferentCandidate(stored, command);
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
  private static void rejectDifferentCandidate(
      ModerationDecision previous, ModerationDecisionCommand command) {
    String stored = previous.getContentHash();
    if (ContentHash.isSha256(stored) && !stored.equals(ContentHash.sha256(command.candidate()))) {
      throw new IdempotencyKeyReusedException();
    }
  }

  /** MOD-H14: sin proveedor, el respaldo bloquea lo claro; nunca ALLOW (H-1).
   * @param command candidato, contexto y clave de idempotencia
   * @param latency latencia hasta la degradación, en ms
   * @param replaceLegacy true si reemplaza un ALLOW v1.1 sin severidad
   * @return el BLOCK del respaldo o el PENDING vigente */
  private ModerationDecision decideWithoutProvider(
      ModerationDecisionCommand command, long latency, boolean replaceLegacy) {
    return switch (fallback.evaluate(command.candidate())) {
      case THREAT -> persist(
          fallbackBlock(command, latency, ModerationSeverity.ALTA, ModerationCategory.THREAT),
          command, replaceLegacy);
      case INSULT -> persist(
          fallbackBlock(command, latency, ModerationSeverity.MEDIA, ModerationCategory.OFFENSIVE),
          command, replaceLegacy);
      case SELF_HARM -> degradeToPendingAndEnqueue(
          command, latency, replaceLegacy,
          new Pending(SELF_HARM_PRIORITY,
              fallback.alertsSelfHarm() ? ModerationCategory.SELF_HARM.name() : null));
      case NONE -> degradeToPendingAndEnqueue(
          command, latency, replaceLegacy, new Pending(0, null));
    };
  }

  /** FR-060 / FR-061: con curso sin IA, la moderación decide solo con detectores
   * deterministas. THREAT e INSULT bloquean con severidad ALTA/MEDIA y
   * classifier_used deterministic; SELF_HARM queda PENDING sin re-moderación
   * con modelo; NONE se publica ALLOW deterministic con marca interna en log y métrica.
   * @param command candidato, contexto y clave de idempotencia
   * @param replaceLegacy true si reemplaza un ALLOW v1.1 sin severidad
   * @return decisión determinista */
  private ModerationDecision decideWithoutAi(
      ModerationDecisionCommand command, boolean replaceLegacy) {
    return switch (fallback.evaluate(command.candidate())) {
      case THREAT -> persist(
          fallbackBlock(command, 0L, ModerationSeverity.ALTA, ModerationCategory.THREAT),
          command, replaceLegacy);
      case INSULT -> persist(
          fallbackBlock(command, 0L, ModerationSeverity.MEDIA, ModerationCategory.OFFENSIVE),
          command, replaceLegacy);
      case SELF_HARM -> degradeToPendingWithoutEnqueue(
          command, 0L, replaceLegacy,
          new Pending(SELF_HARM_PRIORITY,
              fallback.alertsSelfHarm() ? ModerationCategory.SELF_HARM.name() : null));
      case NONE -> allowWithoutAi(command, replaceLegacy);
    };
  }

  /** Publica ALLOW deterministic con severidad BAJA, log específico y métrica interna.
   * @param command candidato, contexto y clave de idempotencia
   * @param replaceLegacy true si reemplaza un ALLOW v1.1 sin severidad
   * @return decisión ALLOW guardada */
  private ModerationDecision allowWithoutAi(
      ModerationDecisionCommand command, boolean replaceLegacy) {
    String key = command.messageId();
    ModerationDecision decision =
        ModerationDecision.verdict(
            key,
            FALLBACK_CLASSIFIER,
            0L,
            ContentHash.sha256(command.candidate()),
            new ModerationDecision.Outcome(ModerationSeverity.BAJA, null));
    LOG.info(
        "Moderación sin IA: ALLOW deterministic para idempotency_key='{}', course_cohort_id='{}', unverified_no_ai=true",
        LogSafe.value(key), LogSafe.value(command.courseId()));
    if (metrics != null) {
      metrics.recordUnverifiedNoAi(command.courseId());
    }
    return persist(decision, command, replaceLegacy);
  }

  /** Guarda el PENDING sin encolarlo en re-moderación con modelo.
   * @param command candidato, contexto y clave de idempotencia
   * @param latency latencia, en ms
   * @param replaceLegacy true si reemplaza un ALLOW v1.1 sin severidad
   * @param how prioridad en la cola y categoría del PENDING
   * @return el PENDING vigente */
  private ModerationDecision degradeToPendingWithoutEnqueue(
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
            ModerationReasonCode.CONTEXTUAL_UNAVAILABLE);
    ModerationDecision pending = how.category() == null ? base : base.withCategory(how.category());
    return persist(pending, command, replaceLegacy);
  }

  /** Determina si el curso tiene IA deshabilitada.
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

  private static ModerationDecision fallbackBlock(
      ModerationDecisionCommand command,
      long latency,
      ModerationSeverity severity,
      ModerationCategory category) {
    String key = command.messageId();
    LOG.info("Sin proveedor: el respaldo sin IA bloquea idempotency_key='{}' con {} {}.",
        LogSafe.value(key), severity, category);
    return ModerationDecision.verdict(
        key, FALLBACK_CLASSIFIER, latency, ContentHash.sha256(command.candidate()),
        new ModerationDecision.Outcome(severity, category));
  }

  /** Prioridad en la cola y categoría que lleva el PENDING.
   * @param priority 0 normal; 1 posible autolesión
   * @param category categoría del PENDING, o {@code null} */
  private record Pending(int priority, String category) { }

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
            ModerationReasonCode.CONTEXTUAL_UNAVAILABLE);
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
