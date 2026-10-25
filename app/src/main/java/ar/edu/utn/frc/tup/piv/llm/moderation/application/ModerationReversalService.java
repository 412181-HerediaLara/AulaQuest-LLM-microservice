package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Registra que un docente o ADMIN revirtió en chat un bloqueo nuestro
 * ({@code MODERATION_DECISION_REVERSED}, contrato §5.3). Solo es una métrica de
 * falsos positivos por proveedor y severidad: nunca cambia ni reabre la
 * decisión, y no guarda texto. */
@Service
public class ModerationReversalService {

  /** Bloqueos nuestros que chat revirtió, por proveedor y severidad. */
  static final String FALSE_POSITIVES = "llm.moderation.false_positive";

  /** Etiqueta cuando la decisión no registró proveedor. */
  static final String UNKNOWN = "unknown";

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationReversalService.class);

  /** Qué pasó con una reversión recibida. */
  public enum Outcome {
    /** Se contó como falso positivo. */
    COUNTED,
    /** No existe una decisión con ese id: se descarta. */
    UNKNOWN_DECISION,
    /** Decision belongs to another message. */
    MESSAGE_MISMATCH,
    /** La decisión no es un BLOCK: no hay bloqueo que revertir. */
    NOT_A_BLOCK
  }

  /** Decisiones append-only. */
  private final ModerationDecisionRepositoryPort decisions;

  /** Registro Micrometer, o {@code null} si no hay uno. */
  private final MeterRegistry meters;

  /** @param decisionsParam decisiones append-only
   * @param metersParam registro Micrometer, o {@code null} si no hay uno */
  @Autowired
  public ModerationReversalService(
      ModerationDecisionRepositoryPort decisionsParam,
      @Autowired(required = false) MeterRegistry metersParam) {
    this.decisions = decisionsParam;
    this.meters = metersParam;
  }

  /** No pensado para extensión.
   * @param decisionId {@code decision_id} de la decisión final que chat revirtió
   * @return qué se hizo con la reversión */
  public Outcome record(UUID decisionId) {
    return record(null, decisionId);
  }

  /** @param messageId message claimed by the producer
   * @param decisionId persisted decision
   * @return outcome without changing the decision */
  public Outcome record(String messageId, UUID decisionId) {
    Optional<ModerationDecision> found = decisions.findByDecisionId(decisionId);
    if (found.isEmpty()) {
      LOG.warn("Reversión descartada: decisión desconocida [decision_id={}]", decisionId);
      return Outcome.UNKNOWN_DECISION;
    }
    ModerationDecision decision = found.get();
    if (messageId != null && !messageId.equals(decision.getMessageId())) {
      return Outcome.MESSAGE_MISMATCH;
    }
    if (decision.getDecision() != ModerationDecisionEnum.BLOCK) {
      LOG.warn(
          "Reversión descartada: la decisión no es un BLOCK [decision_id={}, decision={}]",
          decisionId,
          decision.getDecision());
      return Outcome.NOT_A_BLOCK;
    }
    String provider = orUnknown(decision.getClassifierUsed());
    String severity = orUnknown(wireSeverity(decision.getSeverity()));
    if (meters != null) {
      countAfterCommit(provider, severity);
    }
    LOG.info(
        "Falso positivo registrado [decision_id={}, provider={}, severity={}]",
        decisionId,
        provider,
        severity);
    return Outcome.COUNTED;
  }

  /** Micrometer no es transaccional: dentro de la transacción del consumidor se
   * cuenta recién al confirmar, así un commit fallido y su reentrega no suman dos
   * veces. Fuera de una transacción se cuenta en el acto.
   * @param provider etiqueta de proveedor
   * @param severity etiqueta de severidad en el cable */
  private void countAfterCommit(String provider, String severity) {
    Runnable count =
        () -> meters.counter(FALSE_POSITIVES, "provider", provider, "severity", severity).increment();
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      count.run();
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            count.run();
          }
        });
  }

  private static String wireSeverity(String stored) {
    try {
      return ModerationSeverity.toWire(stored);
    } catch (IllegalArgumentException unknownValue) {
      return null;
    }
  }

  private static String orUnknown(String value) {
    return value == null || value.isBlank() ? UNKNOWN : value;
  }
}
