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
  /** Severidad BAJA/MEDIA/ALTA (EP-08); {@code null} en PENDING y en v1.1. */
  private final String severity;
  /** Categoría pública de un BLOCK (EP-08); {@code null} si no es BLOCK. */
  private final String category;

  /** Lo que EP-08 agrega a la decisión: severidad y categoría.
   * @param severity BAJA/MEDIA/ALTA, o {@code null}
   * @param category categoría pública de un BLOCK, o {@code null} */
  private record Rating(String severity, String category) { }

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
    this(messageIdParam, decisionParam, classifierRun, incidentIdParam, contentHashParam,
        degradationReasonParam, null);
  }

  // EP-08: severidad y categoría (7 parámetros: privado, lo usan las fábricas).
  private ModerationDecision(
      String messageIdParam,
      ModerationDecisionEnum decisionParam,
      ClassifierRun classifierRun,
      UUID incidentIdParam,
      String contentHashParam,
      String degradationReasonParam,
      Rating ratingParam) {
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
    Rating rating = ratingParam != null ? ratingParam : new Rating(null, null);
    this.severity = rating.severity();
    this.category = rating.category();

    // ALLOW conserva el id recibido: v1.1 lo pasa null (no abre incidente);
    // EP-08 pasa el decision_id del contrato 1.2.0.
    if (decisionParam == ModerationDecisionEnum.ALLOW) {
      this.incidentId = incidentIdParam;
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

  /** ALLOW de EP-08 (H03-02), con severidad y decision_id (contrato 1.2.0).
   * @param messageId id del mensaje evaluado
   * @param run proveedor, motivo y latencia de la clasificación
   * @param contentHash hash del contenido del mensaje evaluado
   * @param severity severidad asignada (BAJA en ALLOW)
   * @return una decisión de tipo ALLOW */
  public static ModerationDecision allow(
      String messageId, ClassifierRun run, String contentHash, String severity) {
    return new ModerationDecision(
        messageId, ModerationDecisionEnum.ALLOW, run, UUID.randomUUID(), contentHash, null,
        new Rating(severity, null));
  }

  /** Severidad y categoría pública que salen de una clasificación.
   * @param severity severidad asignada por el clasificador
   * @param category categoría pública; solo cuenta si bloquea */
  public record Outcome(ModerationSeverity severity, ModerationCategory category) { }

  /** @param messageId id del mensaje evaluado
   * @param provider proveedor que clasificó
   * @param latencyMs latencia de la clasificación, en milisegundos
   * @param contentHash hash del contenido del mensaje evaluado
   * @param outcome severidad y categoría que salieron de la clasificación
   * @return ALLOW o BLOCK de EP-08, con decision_id y severidad */
  public static ModerationDecision verdict(
      String messageId,
      String provider,
      long latencyMs,
      String contentHash,
      Outcome outcome) {
    ModerationSeverity severity = outcome.severity();
    ModerationCategory category = outcome.category();
    // La severidad manda: BAJA publica (ALLOW); MEDIA y ALTA bloquean.
    // Así nunca sale BLOCK/BAJA, que chat no sabría tratar.
    if (severity == ModerationSeverity.BAJA) {
      return allow(
          messageId,
          new ClassifierRun(ModerationReasonCode.CLEAN, provider, latencyMs),
          contentHash,
          severity.name());
    }
    ModerationCategory shown = category != null ? category : ModerationCategory.OTHER;
    return new ModerationDecision(
        messageId,
        ModerationDecisionEnum.BLOCK,
        new ClassifierRun(ModerationReasonCode.CONTEXTUAL_BLOCK, provider, latencyMs),
        UUID.randomUUID(),
        contentHash,
        null,
        new Rating(severity.name(), shown.name()));
  }

  /** @param messageId id del mensaje evaluado
   * @param run proveedor, motivo y latencia de la clasificación
   * @param contentHash hash del contenido del mensaje evaluado
   * @param incidentId id de la decisión de bloqueo
   * @param severity severidad asignada (MEDIA o ALTA)
   * @return un BLOCK sin categoría pública (la ponen las fábricas de EP-08) */
  public static ModerationDecision block(
      String messageId, ClassifierRun run, String contentHash, UUID incidentId, String severity) {
    return new ModerationDecision(
        messageId,
        ModerationDecisionEnum.BLOCK,
        run,
        incidentId,
        contentHash,
        null,
        new Rating(severity, null));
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

  /** @param severityParam severidad BAJA/MEDIA/ALTA, o {@code null}
   * @return copia de esta decisión con esa severidad (EP-08, al leer la base) */
  public ModerationDecision withSeverity(String severityParam) {
    return new ModerationDecision(
        messageId,
        decision,
        new ClassifierRun(reasonCode, classifierUsed, latencyMs),
        incidentId,
        contentHash,
        degradationReason,
        new Rating(severityParam, category));
  }

  /** @param categoryParam categoría pública, o {@code null}
   * @return copia de esta decisión con esa categoría (EP-08, al leer la base) */
  public ModerationDecision withCategory(String categoryParam) {
    return new ModerationDecision(
        messageId,
        decision,
        new ClassifierRun(reasonCode, classifierUsed, latencyMs),
        incidentId,
        contentHash,
        degradationReason,
        new Rating(severity, categoryParam));
  }

  /** @param reasonParam motivo de degradación, o {@code null}
   * @return copia de esta decisión con ese motivo de degradación */
  public ModerationDecision withDegradationReason(String reasonParam) {
    return new ModerationDecision(
        messageId,
        decision,
        new ClassifierRun(reasonCode, classifierUsed, latencyMs),
        incidentId,
        contentHash,
        reasonParam,
        new Rating(severity, category));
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

  /** @return id de la decisión ({@code decision_id} del contrato 1.2.0; en el
   * flujo v1.1, id del incidente y {@code null} en ALLOW) */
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

  /** @return severidad BAJA/MEDIA/ALTA, o {@code null} si no aplica */
  public String getSeverity() {
    return severity;
  }

  /** @return categoría pública de un BLOCK, o {@code null} si no aplica */
  public String getCategory() {
    return category;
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
        && Objects.equals(degradationReason, that.degradationReason)
        && Objects.equals(severity, that.severity)
        && Objects.equals(category, that.category);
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
        degradationReason,
        severity,
        category);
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
        + ", severity='"
        + severity
        + '\''
        + ", category='"
        + category
        + '\''
        + '}';
  }
}
