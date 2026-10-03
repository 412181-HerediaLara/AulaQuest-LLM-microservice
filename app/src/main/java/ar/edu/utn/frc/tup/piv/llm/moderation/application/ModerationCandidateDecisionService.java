package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationCandidateDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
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
  /** Score o categoría a severidad. */
  private final SeverityClassifier severityClassifier;
  /** Límite de la clasificación, en ms. */
  private final long timeoutMs;
  /** Transacción corta que envuelve guardar el PENDING y encolarlo. */
  private final TransactionOperations transaction;

  /** @param repositoryParam decisiones append-only
   * @param queueParam cola de re-moderación
   * @param routerParam Round Robin de proveedores
   * @param severityParam clasificador de severidad
   * @param timeoutMsParam límite de la clasificación, en ms
   * @param transactionParam transacción corta de guardar y encolar el PENDING */
  @Autowired
  public ModerationCandidateDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      ModerationRemoderationQueuePort queueParam,
      RoundRobinModerationRouter routerParam,
      SeverityClassifier severityParam,
      @Value("${llm.moderation.timeout-ms:800}") long timeoutMsParam,
      TransactionOperations transactionParam) {
    this.repository = repositoryParam;
    this.remoderationQueue = queueParam;
    this.router = routerParam;
    this.severityClassifier = severityParam;
    this.timeoutMs = Math.max(1, timeoutMsParam);
    this.transaction = transactionParam;
  }

  /** Sin transacción real (pruebas con puertos simulados).
   * @param repositoryParam decisiones append-only
   * @param queueParam cola de re-moderación
   * @param routerParam Round Robin de proveedores
   * @param severityParam clasificador de severidad
   * @param timeoutMsParam límite de la clasificación, en ms */
  public ModerationCandidateDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      ModerationRemoderationQueuePort queueParam,
      RoundRobinModerationRouter routerParam,
      SeverityClassifier severityParam,
      long timeoutMsParam) {
    this(
        repositoryParam,
        queueParam,
        routerParam,
        severityParam,
        timeoutMsParam,
        TransactionOperations.withoutTransaction());
  }

  /** Con el límite por defecto de 800 ms.
   * @param repositoryParam decisiones append-only
   * @param queueParam cola de re-moderación
   * @param routerParam Round Robin de proveedores
   * @param severityParam clasificador de severidad */
  public ModerationCandidateDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      ModerationRemoderationQueuePort queueParam,
      RoundRobinModerationRouter routerParam,
      SeverityClassifier severityParam) {
    this(repositoryParam, queueParam, routerParam, severityParam, DEFAULT_TIMEOUT_MS);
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
      if (!isLegacyVerdict(previous)) {
        rejectDifferentCandidate(previous, command);
        LOG.debug("Decisión idempotente recuperada para idempotency_key='{}'", loggedKey);
        return previous;
      }
      replaceLegacy = true;
    }

    long start = System.currentTimeMillis();
    Optional<ClassificationResult> result = classify(command, loggedKey);
    if (result.isEmpty()) {
      return degradeToPendingAndEnqueue(
          key, command, System.currentTimeMillis() - start, replaceLegacy);
    }

    ClassificationResult classification = result.get();
    long latency = System.currentTimeMillis() - start;
    String provider = classification.provider();
    ModerationDecision decision =
        ModerationDecision.verdict(
            key,
            provider,
            latency,
            hash(command.candidate()),
            severityClassifier.severity(classification));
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
  private Optional<ClassificationResult> classify(
      ModerationDecisionCommand command, String loggedKey) {
    Future<Optional<ClassificationResult>> task;
    try {
      task = classifications.submit(() -> router.classify(toClassificationRequest(command)));
    } catch (RejectedExecutionException e) {
      LOG.warn("Clasificador no disponible para idempotency_key='{}': PENDING.", loggedKey);
      return Optional.empty();
    }
    try {
      Optional<ClassificationResult> result = task.get(timeoutMs, TimeUnit.MILLISECONDS);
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

  /** Persiste de forma idempotente, sin el texto del candidato (E-7).
   * @param decision decisión a guardar
   * @param command comando con curso y rol
   * @param replaceLegacy true si reemplaza un veredicto v1.1 sin severidad
   * @return la decisión vigente de la clave */
  private ModerationDecision persist(
      ModerationDecision decision, ModerationDecisionCommand command, boolean replaceLegacy) {
    if (replaceLegacy) {
      return repository.replaceLatest(decision, command.courseId(), command.senderRole(), null);
    }
    return repository.insertIfAbsent(decision, command.courseId(), command.senderRole(), null);
  }

  /** Un veredicto v1.1 (ALLOW o BLOCK sin severidad) no cumple el contrato
   * 1.2.x, que exige severidad: se vuelve a clasificar.
   * @param previous decisión vigente de la clave
   * @return true si es un veredicto v1.1 */
  private static boolean isLegacyVerdict(ModerationDecision previous) {
    ModerationDecisionEnum verdict = previous.getDecision();
    return previous.getSeverity() == null
        && (verdict == ModerationDecisionEnum.ALLOW || verdict == ModerationDecisionEnum.BLOCK);
  }

  /** Misma clave con otro candidato: no hereda el veredicto anterior. Sin
   * SHA-256 guardado (v1.1) no hay con qué comparar.
   * @param previous decisión vigente de la clave
   * @param command pedido actual */
  private static void rejectDifferentCandidate(
      ModerationDecision previous, ModerationDecisionCommand command) {
    String stored = previous.getContentHash();
    if (stored != null && stored.matches("[0-9a-f]{64}") && !stored.equals(hash(command.candidate()))) {
      throw new IdempotencyKeyReusedException();
    }
  }

  /** H06-03: guarda el PENDING y lo encola si sigue PENDING (tx corta).
   * @param key clave de idempotencia
   * @param command candidato y contexto
   * @param latency latencia hasta la degradación, en ms
   * @param replaceLegacy true si reemplaza un veredicto v1.1 sin severidad
   * @return el PENDING vigente */
  private ModerationDecision degradeToPendingAndEnqueue(
      String key, ModerationDecisionCommand command, long latency, boolean replaceLegacy) {
    ModerationDecision pending =
        ModerationDecision.pending(
            key,
            new ModerationDecision.ClassifierRun(
                ModerationReasonCode.ENGINE_UNAVAILABLE, "none", latency),
            hash(command.candidate()),
            ModerationReasonCode.CONTEXTUAL_UNAVAILABLE);
    return transaction.execute(
        txStatus -> {
          ModerationDecision persisted = persist(pending, command, replaceLegacy);
          if (persisted.getDecision() == ModerationDecisionEnum.PENDING) {
            remoderationQueue.enqueue(
                new RemoderationWorkItem(
                    0L,
                    key,
                    new RemoderationWorkItem.Origin(command.courseId(), command.senderId()),
                    command.candidate(),
                    command.context(),
                    0));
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

  /** @param text texto a resumir
   * @return SHA-256 en hexadecimal (64 caracteres) del texto, nunca el texto */
  private static String hash(String text) {
    if (text == null) {
      return "";
    }
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 no disponible en la JVM", e);
    }
  }
}
