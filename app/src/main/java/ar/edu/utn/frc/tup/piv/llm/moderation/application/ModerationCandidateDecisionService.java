package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationCandidateDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Caso de uso central de EP-08 (H03-01): candidato + contexto a veredicto con
 * severidad. Chequea idempotencia antes de gastar cuota, clasifica con el Round
 * Robin y acota la llamada a timeoutMs (H03-06); si vence o no hay proveedor
 * queda PENDING y se encola, nunca ALLOW (H-1). */
@Service
public class ModerationCandidateDecisionService implements ModerationCandidateDecisionUseCase {

  /** Logger de la clase. */
  private static final Logger LOG =
      LoggerFactory.getLogger(ModerationCandidateDecisionService.class);
  /** Límite por defecto hacia notificaciones, en ms (contrato 1.2.0). */
  private static final long DEFAULT_TIMEOUT_MS = 800;
  /** Capacidad inicial del texto etiquetado para el clasificador. */
  private static final int LABELED_TEXT_CAPACITY = 256;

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

  /** @param repositoryParam decisiones append-only
   * @param queueParam cola de re-moderación
   * @param routerParam Round Robin de proveedores
   * @param severityParam clasificador de severidad
   * @param timeoutMsParam límite de la clasificación, en ms */
  @Autowired
  public ModerationCandidateDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      ModerationRemoderationQueuePort queueParam,
      RoundRobinModerationRouter routerParam,
      SeverityClassifier severityParam,
      @Value("${llm.moderation.timeout-ms:800}") long timeoutMsParam) {
    this.repository = repositoryParam;
    this.remoderationQueue = queueParam;
    this.router = routerParam;
    this.severityClassifier = severityParam;
    this.timeoutMs = Math.max(1, timeoutMsParam);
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
  @Transactional
  public ModerationDecision decideCandidate(ModerationDecisionCommand command) {
    String key = command.messageId();

    Optional<ModerationDecision> existing = repository.findLatestByKey(key);
    if (existing.isPresent()) {
      LOG.debug("Decisión idempotente recuperada para idempotency_key='{}'", key);
      return existing.get();
    }

    long start = System.currentTimeMillis();
    Optional<ClassificationResult> result;
    try {
      result =
          CompletableFuture.supplyAsync(() -> router.classify(toClassificationRequest(command)))
              .orTimeout(timeoutMs, TimeUnit.MILLISECONDS)
              .join();
    } catch (RuntimeException e) {
      LOG.warn("Timeout de {} ms para idempotency_key='{}': PENDING (nunca ALLOW).", timeoutMs, key);
      return degradeToPendingAndEnqueue(key, command, System.currentTimeMillis() - start);
    }
    if (result.isEmpty()) {
      LOG.warn("Sin proveedor disponible para idempotency_key='{}': PENDING.", key);
      return degradeToPendingAndEnqueue(key, command, System.currentTimeMillis() - start);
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
        key, decision.getDecision(), decision.getSeverity(), provider, latency);
    return persist(decision, command);
  }

  /** Persiste de forma idempotente, sin el texto del candidato (E-7).
   * @param decision decisión a guardar
   * @param command comando con curso y rol
   * @return la decisión vigente de la clave */
  private ModerationDecision persist(ModerationDecision decision, ModerationDecisionCommand command) {
    return repository.insertIfAbsent(decision, command.courseId(), command.senderRole(), null);
  }

  /** H06-03: guarda el PENDING y encola el candidato en la misma transacción;
   * si el encolado falla, revierte y no queda un PENDING huérfano.
   * @param key clave de idempotencia
   * @param command candidato y contexto
   * @param latency latencia hasta la degradación, en ms
   * @return el PENDING vigente */
  private ModerationDecision degradeToPendingAndEnqueue(
      String key, ModerationDecisionCommand command, long latency) {
    ModerationDecision pending =
        ModerationDecision.pending(
            key,
            new ModerationDecision.ClassifierRun(
                ModerationReasonCode.ENGINE_UNAVAILABLE, "none", latency),
            hash(command.candidate()),
            ModerationReasonCode.CONTEXTUAL_UNAVAILABLE);
    ModerationDecision persisted = persist(pending, command);
    remoderationQueue.enqueue(
        new RemoderationWorkItem(
            0L,
            key,
            new RemoderationWorkItem.Origin(command.courseId(), command.senderId()),
            command.candidate(),
            command.context(),
            0));
    return persisted;
  }

  /** Etiqueta el texto por posición para que el clasificador sepa cuál se juzga:
   * [-2] ... [-1] ... [CANDIDATO] ... [1] ...
   * @param command candidato y contexto
   * @return solicitud de clasificación */
  private ClassificationRequest toClassificationRequest(ModerationDecisionCommand command) {
    List<ContextMessage> ordered =
        command.context().stream().sorted(Comparator.comparingInt(ContextMessage::position)).toList();
    StringBuilder labeled = new StringBuilder(LABELED_TEXT_CAPACITY);
    ordered.stream()
        .filter(c -> c.position() < 0)
        .forEach(c -> labeled.append('[').append(c.position()).append("] ").append(c.text()).append(' '));
    labeled.append("[CANDIDATO] ").append(command.candidate());
    ordered.stream()
        .filter(c -> c.position() > 0)
        .forEach(c -> labeled.append(" [").append(c.position()).append("] ").append(c.text()));
    return new ClassificationRequest(
        labeled.toString(), command.context(), command.courseId(), command.senderRole());
  }

  /** @param text texto a resumir
   * @return hash corto del texto, nunca el texto */
  private static String hash(String text) {
    return text == null ? "" : Integer.toHexString(text.hashCode());
  }
}
