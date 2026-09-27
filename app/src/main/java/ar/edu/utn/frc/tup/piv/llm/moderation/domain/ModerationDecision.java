package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.Objects;
import java.util.UUID;

/** Entidad raíz de dominio inmutable que representa una decisión de moderación
 * con sus invariantes. */
public final class ModerationDecision {

  /** Id del mensaje evaluado. */
  private final String messageId;
  /** Decisión tomada sobre el mensaje. */
  private final ModerationDecisionEnum decision;
  /** Código de motivo de la decisión. */
  private final String reasonCode;
  /** Detector o clasificador que produjo la decisión. */
  private final String classifierUsed;
  /** Latencia de la clasificación, en milisegundos. */
  private final long latencyMs;
  /** Id del incidente asociado, o {@code null} si la decisión fue ALLOW. */
  private final UUID incidentId;
  /** Hash del contenido del mensaje evaluado. */
  private final String contentHash;
  /** Motivo de degradación del servicio de moderación, si aplica. */
  private final String degradationReason;

  /** Qué detector clasificó el mensaje, por qué y cuánto tardó.
   * @param reasonCode código de motivo de la clasificación
   * @param classifierUsed detector o clasificador que produjo la clasificación
   * @param latencyMs latencia de la clasificación, en milisegundos */
  public record ClassifierRun(String reasonCode, String classifierUsed, long latencyMs) { }

  /** @param messageIdParam id del mensaje evaluado
   * @param decisionParam decisión tomada sobre el mensaje
   * @param classifierRun detector, motivo y latencia de la clasificación
   * @param incidentIdParam id del incidente asociado (ignorado si ALLOW)
   * @param contentHashParam hash del contenido del mensaje evaluado */
  public ModerationDecision(
      String messageIdParam,
      ModerationDecisionEnum decisionParam,
      ClassifierRun classifierRun,
      UUID incidentIdParam,
      String contentHashParam) {
    this(messageIdParam, decisionParam, classifierRun, incidentIdParam, contentHashParam, null);
  }

  /** @param messageIdParam id del mensaje evaluado
   * @param decisionParam decisión tomada sobre el mensaje
   * @param classifierRun detector, motivo y latencia de la clasificación
   * @param incidentIdParam id del incidente asociado (ignorado si ALLOW)
   * @param contentHashParam hash del contenido del mensaje evaluado
   * @param degradationReasonParam motivo de degradación del servicio */
  public ModerationDecision(
      String messageIdParam,
      ModerationDecisionEnum decisionParam,
      ClassifierRun classifierRun,
      UUID incidentIdParam,
      String contentHashParam,
      String degradationReasonParam) {
    if (messageIdParam == null || messageIdParam.isBlank()) {
      throw new IllegalArgumentException("message_id no puede ser nulo ni vacío.");
    }
    this.messageId = messageIdParam;
    this.decision = Objects.requireNonNull(decisionParam, "decision no puede ser nula.");
    this.reasonCode =
        Objects.requireNonNull(classifierRun.reasonCode(), "reason_code no puede ser nulo.");
    this.classifierUsed =
        Objects.requireNonNull(
            classifierRun.classifierUsed(), "classifier_used no puede ser nulo.");
    this.latencyMs = Math.max(0, classifierRun.latencyMs());
    this.contentHash = contentHashParam != null ? contentHashParam : "";
    this.degradationReason = degradationReasonParam;

    if (decisionParam == ModerationDecisionEnum.ALLOW) {
      this.incidentId = null;
    } else {
      this.incidentId = incidentIdParam != null ? incidentIdParam : UUID.randomUUID();
    }
  }

  /** @param messageId id del mensaje evaluado
   * @param reasonCode código de motivo de la clasificación
   * @param classifierUsed detector o clasificador que produjo la clasificación
   * @param latencyMs latencia de la clasificación, en milisegundos
   * @param contentHash hash del contenido del mensaje evaluado
   * @return una decisión de tipo ALLOW */
  public static ModerationDecision allow(
      String messageId,
      String reasonCode,
      String classifierUsed,
      long latencyMs,
      String contentHash) {
    return new ModerationDecision(
        messageId,
        ModerationDecisionEnum.ALLOW,
        new ClassifierRun(reasonCode, classifierUsed, latencyMs),
        null,
        contentHash,
        null);
  }

  /** @param messageId id del mensaje evaluado
   * @param run detector, motivo y latencia de la clasificación
   * @param contentHash hash del contenido del mensaje evaluado
   * @param incidentId id del incidente de bloqueo asociado
   * @return una decisión de tipo BLOCK */
  public static ModerationDecision block(
      String messageId, ClassifierRun run, String contentHash, UUID incidentId) {
    return new ModerationDecision(
        messageId, ModerationDecisionEnum.BLOCK, run, incidentId, contentHash, null);
  }

  /** @param messageId id del mensaje evaluado
   * @param reasonCode código de motivo de la clasificación
   * @param classifierUsed detector o clasificador que produjo la clasificación
   * @param latencyMs latencia de la clasificación, en milisegundos
   * @param contentHash hash del contenido del mensaje evaluado
   * @return una decisión de tipo PENDING sin motivo de degradación */
  public static ModerationDecision pending(
      String messageId,
      String reasonCode,
      String classifierUsed,
      long latencyMs,
      String contentHash) {
    return pending(
        messageId, new ClassifierRun(reasonCode, classifierUsed, latencyMs), contentHash, null);
  }

  /** @param messageId id del mensaje evaluado
   * @param run detector, motivo y latencia de la clasificación
   * @param contentHash hash del contenido del mensaje evaluado
   * @param degradationReason motivo de degradación del servicio de moderación
   * @return una decisión de tipo PENDING */
  public static ModerationDecision pending(
      String messageId, ClassifierRun run, String contentHash, String degradationReason) {
    return new ModerationDecision(
        messageId, ModerationDecisionEnum.PENDING, run, UUID.randomUUID(), contentHash,
        degradationReason);
  }

  /** @param messageId id del mensaje evaluado
   * @param run detector, motivo y latencia de la clasificación
   * @param contentHash hash del contenido del mensaje evaluado
   * @param degradationReason motivo de degradación del servicio de moderación
   * @return una decisión de tipo PENDING_REVIEW */
  public static ModerationDecision pendingReview(
      String messageId, ClassifierRun run, String contentHash, String degradationReason) {
    return new ModerationDecision(
        messageId, ModerationDecisionEnum.PENDING_REVIEW, run, UUID.randomUUID(), contentHash,
        degradationReason);
  }

  /** @return {@code true} si la decisión requiere persistir el texto */
  public boolean shouldPersistText() {
    return this.decision != ModerationDecisionEnum.ALLOW;
  }

  /** @return id del mensaje evaluado */
  public String getMessageId() {
    return messageId;
  }

  /** @return decisión tomada sobre el mensaje */
  public ModerationDecisionEnum getDecision() {
    return decision;
  }

  /** @return código de motivo de la decisión */
  public String getReasonCode() {
    return reasonCode;
  }

  /** @return detector o clasificador que produjo la decisión */
  public String getClassifierUsed() {
    return classifierUsed;
  }

  /** @return latencia de la clasificación, en milisegundos */
  public long getLatencyMs() {
    return latencyMs;
  }

  /** @return id del incidente, o {@code null} si la decisión fue ALLOW */
  public UUID getIncidentId() {
    return incidentId;
  }

  /** @return hash del contenido del mensaje evaluado */
  public String getContentHash() {
    return contentHash;
  }

  /** @return motivo de degradación del servicio de moderación, o {@code null} */
  public String getDegradationReason() {
    return degradationReason;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof ModerationDecision that)) {
      return false;
    }
    return latencyMs == that.latencyMs
        && Objects.equals(messageId, that.messageId)
        && decision == that.decision
        && Objects.equals(reasonCode, that.reasonCode)
        && Objects.equals(classifierUsed, that.classifierUsed)
        && Objects.equals(incidentId, that.incidentId)
        && Objects.equals(contentHash, that.contentHash)
        && Objects.equals(degradationReason, that.degradationReason);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        messageId,
        decision,
        reasonCode,
        classifierUsed,
        latencyMs,
        incidentId,
        contentHash,
        degradationReason);
  }

  @Override
  public String toString() {
    return "ModerationDecision{"
        + "messageId='"
        + messageId
        + '\''
        + ", decision="
        + decision
        + ", reasonCode='"
        + reasonCode
        + '\''
        + ", classifierUsed='"
        + classifierUsed
        + '\''
        + ", latencyMs="
        + latencyMs
        + ", incidentId="
        + incidentId
        + ", contentHash='"
        + contentHash
        + '\''
        + ", degradationReason='"
        + degradationReason
        + '\''
        + '}';
  }
}
