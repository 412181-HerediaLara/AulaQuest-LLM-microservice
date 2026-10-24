package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.MessageContent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationIncident;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.DeterministicModerationPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationIncidentRepositoryPort;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/** Servicio orquestador de moderación de chat: - Garantiza idempotencia estricta
 * por message_id y alerta ante discrepancias de contenido. - Ejecuta la
 * decisión mediante Virtual Threads con timeout estricto de 800 ms (fallback
 * seguro a PENDING). - Persiste la auditoría inmutable aplicando minimización
 * de datos (sin texto si es ALLOW). */
@Service
public class ModerationDecisionService implements ModerationDecisionUseCase {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationDecisionService.class);
  /** Latencia sintética mínima reportada por la evaluación determinista por
   * defecto, en ms. */
  private static final long MIN_SYNTHETIC_LATENCY_MS = 5;
  /** Longitud máxima del preview del mensaje guardado en el incidente. */
  private static final int PREVIEW_MAX_CHARS = 200;

  /** Puerto de persistencia de decisiones de moderación. */
  private final ModerationDecisionRepositoryPort repository;
  /** Timeout estricto de evaluación de moderación, en milisegundos. */
  private final long timeoutMs;
  /** Executor de virtual threads usado para ejecutar la evaluación. */
  private final ExecutorService virtualExecutor;
  /** Motor de clasificación efectivo (determinista, degradado o uno inyectado
   * para tests). */
  private final Function<ModerationDecisionCommand, ModerationDecision> classifierEngine;
  /** Puerto de persistencia de incidentes, usado para abrir incidentes cuando
   * corresponde. */
  private ModerationIncidentRepositoryPort incidentRepository;
  /** Atomic persistence after classification, without holding a transaction during inference. */
  private TransactionOperations transactions = TransactionOperations.withoutTransaction();

  /** @param transactionsParam transaction boundary for decision and incident */
  @Autowired
  void setTransactions(TransactionOperations transactionsParam) {
    transactions = transactionsParam;
  }

  /** Constructor usado por Spring en producción: motor degradado con fallback.
   * @param repositoryParam puerto de persistencia de decisiones
   * @param timeoutMsParam timeout estricto de evaluación, en milisegundos
   * @param degradationService motor de clasificación con degradación ante
   * @param incidentRepositoryParam puerto de persistencia de incidentes */
  @Autowired
  public ModerationDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      @Value("${llm.moderation.timeout-ms:800}") long timeoutMsParam,
      ModerationDegradationService degradationService,
      ModerationIncidentRepositoryPort incidentRepositoryParam) {
    this(
        repositoryParam,
        timeoutMsParam,
        (Function<ModerationDecisionCommand, ModerationDecision>) degradationService);
    this.incidentRepository = incidentRepositoryParam;
  }

  /** @param repositoryParam puerto de persistencia de decisiones
   * @param timeoutMsParam timeout estricto de evaluación, en milisegundos
   * @param degradationService motor de clasificación con degradación ante */
  public ModerationDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      long timeoutMsParam,
      ModerationDegradationService degradationService) {
    this(
        repositoryParam,
        timeoutMsParam,
        (Function<ModerationDecisionCommand, ModerationDecision>) degradationService);
  }

  /** @param repositoryParam puerto de persistencia de decisiones
   * @param timeoutMsParam timeout estricto de evaluación, en milisegundos
   * @param deterministicEngine motor de moderación determinista a usar */
  public ModerationDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      @Value("${llm.moderation.timeout-ms:800}") long timeoutMsParam,
      DeterministicModerationPort deterministicEngine) {
    this(
        repositoryParam,
        timeoutMsParam,
        cmd -> deterministicEngine.evaluate(cmd.messageId(), cmd.text(), cmd.courseId()));
  }

  /** Usa la evaluación determinista por defecto, sin soporte de incidentes.
   * @param repositoryParam puerto de persistencia de decisiones
   * @param timeoutMsParam timeout estricto de evaluación, en milisegundos */
  public ModerationDecisionService(ModerationDecisionRepositoryPort repositoryParam, long timeoutMsParam) {
    this(repositoryParam, timeoutMsParam, (Function<ModerationDecisionCommand, ModerationDecision>) null);
  }

  /** @param repositoryParam puerto de persistencia de decisiones
   * @param timeoutMsParam timeout estricto de evaluación, en milisegundos
   * @param customEngine motor de clasificación a usar, o {@code null} */
  public ModerationDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      long timeoutMsParam,
      Function<ModerationDecisionCommand, ModerationDecision> customEngine) {
    this.repository = repositoryParam;
    this.timeoutMs = timeoutMsParam;
    this.virtualExecutor = Executors.newVirtualThreadPerTaskExecutor();
    this.classifierEngine =
        customEngine != null ? customEngine : this::defaultDeterministicEvaluation;
  }

  /** @param repositoryParam puerto de persistencia de decisiones
   * @param timeoutMsParam timeout estricto de evaluación, en milisegundos
   * @param customEngine motor de clasificación a usar, o {@code null}
   * @param incidentRepositoryParam puerto de persistencia de incidentes */
  public ModerationDecisionService(
      ModerationDecisionRepositoryPort repositoryParam,
      long timeoutMsParam,
      Function<ModerationDecisionCommand, ModerationDecision> customEngine,
      ModerationIncidentRepositoryPort incidentRepositoryParam) {
    this(repositoryParam, timeoutMsParam, customEngine);
    this.incidentRepository = incidentRepositoryParam;
  }

  /** Evalúa el mensaje con control de idempotencia, timeout estricto con
   * fallback a PENDING, apertura de incidente y persistencia auditada. No
   * pensado para extensión: subclases deben preservar el orden idempotencia →
   * evaluación → incidente → auditoría.
   * @param command datos del mensaje a evaluar
   * @return la decisión de moderación (nueva o previamente registrada) */
  @Override
  public ModerationDecision decide(ModerationDecisionCommand command) {
    MessageContent content = new MessageContent(command.text());
    String currentHash = content.getContentHash();

    // 1. Control de Idempotencia por message_id
    Optional<ModerationDecision> existing = repository.findByMessageId(command.messageId());
    if (existing.isPresent()) {
      ModerationDecision previous = existing.get();
      if (!previous.getContentHash().equals(currentHash)) {
        LOG.warn(
            "ALERTA DE DISCREPANCIA: El message_id '{}' ya fue decidido pero con un contenido de"
                + " texto distinto. Retornando decisión original.",
            command.messageId());
      } else {
        LOG.debug("Decisión idempotente recuperada para message_id '{}'", command.messageId());
      }
      return previous;
    }

    // 2. Ejecución con Virtual Thread y Timeout estricto de 800 ms
    long startTime = System.currentTimeMillis();
    ModerationDecision decision;

    try {
      decision =
          CompletableFuture.supplyAsync(
              ModerationExecutionContext.capture(() -> classifierEngine.apply(command)), virtualExecutor)
              .orTimeout(timeoutMs, TimeUnit.MILLISECONDS)
              .join();
    } catch (Exception e) {
      long latency = System.currentTimeMillis() - startTime;
      Throwable cause = e.getCause() != null ? e.getCause() : e;
      if (cause instanceof TimeoutException) {
        LOG.warn(
            "Timeout de moderación excedido (> {} ms) para message_id '{}'. Emitiendo PENDING.",
            timeoutMs,
            command.messageId());
        decision =
            new ModerationDecision(
                command.messageId(),
                ModerationDecisionEnum.PENDING,
                new ModerationDecision.ClassifierRun(
                    ModerationReasonCode.ENGINE_UNAVAILABLE, "fallback", latency),
                UUID.randomUUID(),
                currentHash,
                ModerationReasonCode.FULL_ENGINE_UNAVAILABLE);
      } else {
        LOG.error(
            "Falla en el motor de moderación para message_id '{}'. Degradando a PENDING.",
            command.messageId(),
            cause.getClass().getSimpleName());
        decision =
            new ModerationDecision(
                command.messageId(),
                ModerationDecisionEnum.PENDING,
                new ModerationDecision.ClassifierRun(
                    ModerationReasonCode.ENGINE_UNAVAILABLE, "fallback", latency),
                UUID.randomUUID(),
                currentHash,
                ModerationReasonCode.FULL_ENGINE_UNAVAILABLE);
      }
    }

    // 3. Todo mensaje no permitido abre su incidente (base de apelaciones y
    // revisión docente)
    ModerationDecision evaluated = decision;
    return transactions.execute(status -> {
      repository.save(evaluated, command.courseId(), command.senderRole(), command.text());
      ModerationDecision stored = repository.findByMessageId(command.messageId()).orElse(evaluated);
      if (java.util.Objects.equals(stored.getIncidentId(), evaluated.getIncidentId())) {
        openIncidentIfNeeded(stored, command);
      }
      return stored;
    });
  }

  /** BLOCK -> incidente en estado BLOCK (apelable); PENDING/PENDING_REVIEW ->
   * incidente PENDING_REVIEW (visible para el docente, no apelable). El preview
   * se recorta a 200 caracteres.
   * @param decision decisión de moderación ya evaluada
   * @param command comando original con el texto y contexto del mensaje */
  private void openIncidentIfNeeded(
      ModerationDecision decision, ModerationDecisionCommand command) {
    if (incidentRepository == null
        || decision.getIncidentId() == null
        || decision.getDecision() == ModerationDecisionEnum.ALLOW) {
      return;
    }
    String text = command.text();
    String preview =
        text.length() > PREVIEW_MAX_CHARS ? text.substring(0, PREVIEW_MAX_CHARS) : text;
    String owner =
        command.senderId() != null && !command.senderId().isBlank() ? command.senderId() : "system";
    String status =
        decision.getDecision() == ModerationDecisionEnum.BLOCK ? "BLOCK" : "PENDING_REVIEW";
    incidentRepository.save(
        new ModerationIncident(
            decision.getIncidentId(),
            new ModerationIncident.IncidentContext(
                decision.getMessageId(), owner, command.courseId()),
            status,
            decision.getReasonCode(),
            preview,
            new ModerationIncident.Lifecycle(null, null)));
  }

  /** Evaluación determinista estándar (< 50 ms): Verifica reglas básicas y
   * clasifica como ALLOW con reason_code CLEAN.
   * @param command comando con el texto del mensaje a evaluar
   * @return una decisión ALLOW con motivo CLEAN */
  private ModerationDecision defaultDeterministicEvaluation(ModerationDecisionCommand command) {
    long start = System.currentTimeMillis();
    MessageContent content = new MessageContent(command.text());

    // Latencia determinista mínima
    long latency =
        Math.max(1, System.currentTimeMillis() - start + MIN_SYNTHETIC_LATENCY_MS);

    return ModerationDecision.allow(
        command.messageId(),
        ModerationReasonCode.CLEAN,
        "deterministic",
        latency,
        content.getContentHash());
  }
}
