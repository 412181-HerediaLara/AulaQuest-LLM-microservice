package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/** Evento de dominio emitido cuando un incidente de moderación es revertido
 * (falso positivo), notificando a chat-service y notifications-service el
 * desbloqueo del mensaje (LLM-S12-H02 / T4). Sigue el envelope común de la
 * plataforma (contratos-kafka). */
public final class ModerationResolutionDomainEvent {

  /** Identificador único del evento. */
  private final UUID eventId;
  /** Versión del contrato del evento. */
  private final String version;
  /** Momento en que ocurrió el evento. */
  private final OffsetDateTime occurredAt;
  /** Servicio productor del evento. */
  private final String producer;
  /** Tipo del evento (ej. {@code MESSAGE_UNBLOCKED}). */
  private final String eventType;
  /** Id del mensaje desbloqueado. */
  private final String messageId;
  /** Id del incidente de moderación resuelto. */
  private final UUID incidentId;
  /** Id de curso/cohorte al que pertenece el mensaje. */
  private final String courseId;
  /** Id del alumno autor del mensaje. */
  private final String userId;
  /** Id o rol de quien resolvió el incidente. */
  private final String resolvedBy;
  /** Resultado de la resolución (siempre {@code REVERSED} para este evento). */
  private final String resolution;
  /** Motivo de la resolución. */
  private final String resolutionReason;

  /** Envelope común de eventos de la plataforma (contratos-kafka).
   * @param eventId identificador único del evento
   * @param version versión del contrato del evento
   * @param occurredAt momento en que ocurrió el evento
   * @param producer servicio productor del evento
   * @param eventType tipo del evento */
  public record EventEnvelope(
      UUID eventId, String version, OffsetDateTime occurredAt, String producer, String eventType) { }

  /** Quién resolvió el incidente, con qué resultado y por qué.
   * @param resolvedBy id o rol de quien resolvió el incidente
   * @param resolution resultado de la resolución
   * @param resolutionReason motivo de la resolución */
  public record Resolution(String resolvedBy, String resolution, String resolutionReason) { }

  /** @param messageId id del mensaje desbloqueado
   * @param incidentId id del incidente resuelto
   * @param courseId id de curso/cohorte
   * @param userId id del alumno autor del mensaje */
  public record MessageContext(String messageId, UUID incidentId, String courseId, String userId) { }

  /** @param envelope envelope común del evento
   * @param messageIdParam id del mensaje desbloqueado
   * @param incidentIdParam id del incidente de moderación resuelto
   * @param courseIdParam id de curso/cohorte al que pertenece el mensaje
   * @param userIdParam id del alumno autor del mensaje
   * @param resolutionInfo quién resolvió el incidente, con qué resultado */
  public ModerationResolutionDomainEvent(
      EventEnvelope envelope,
      String messageIdParam,
      UUID incidentIdParam,
      String courseIdParam,
      String userIdParam,
      Resolution resolutionInfo) {
    this.eventId = Objects.requireNonNull(envelope.eventId(), "eventId no puede ser nulo.");
    this.version = Objects.requireNonNull(envelope.version(), "version no puede ser nula.");
    this.occurredAt =
        Objects.requireNonNull(envelope.occurredAt(), "occurredAt no puede ser nulo.");
    this.producer = Objects.requireNonNull(envelope.producer(), "producer no puede ser nulo.");
    this.eventType = Objects.requireNonNull(envelope.eventType(), "eventType no puede ser nulo.");
    this.messageId = messageIdParam;
    this.incidentId = Objects.requireNonNull(incidentIdParam, "incidentId no puede ser nulo.");
    this.courseId = courseIdParam;
    this.userId = userIdParam;
    this.resolvedBy =
        Objects.requireNonNull(resolutionInfo.resolvedBy(), "resolvedBy no puede ser nulo.");
    this.resolution =
        Objects.requireNonNull(resolutionInfo.resolution(), "resolution no puede ser nula.");
    this.resolutionReason = resolutionInfo.resolutionReason();
  }

  /** @param context contexto del mensaje e incidente
   * @param resolvedBy id o rol de quien resolvió el incidente
   * @param resolutionReason motivo de la resolución
   * @return el evento de desbloqueo listo para publicar */
  public static ModerationResolutionDomainEvent ofReversed(
      MessageContext context,
      String resolvedBy,
      String resolutionReason) {
    return new ModerationResolutionDomainEvent(
        new EventEnvelope(
            UUID.randomUUID(), "1.0", OffsetDateTime.now(), "llm-service", "MESSAGE_UNBLOCKED"),
        context.messageId(),
        context.incidentId(),
        context.courseId(),
        context.userId(),
        new Resolution(resolvedBy, "REVERSED", resolutionReason));
  }

  /** @return identificador único del evento */
  public UUID getEventId() {
    return eventId;
  }

  /** @return versión del contrato del evento */
  public String getVersion() {
    return version;
  }

  /** @return momento en que ocurrió el evento */
  public OffsetDateTime getOccurredAt() {
    return occurredAt;
  }

  /** @return servicio productor del evento */
  public String getProducer() {
    return producer;
  }

  /** @return tipo del evento */
  public String getEventType() {
    return eventType;
  }

  /** @return id del mensaje desbloqueado */
  public String getMessageId() {
    return messageId;
  }

  /** @return id del incidente de moderación resuelto */
  public UUID getIncidentId() {
    return incidentId;
  }

  /** @return id de curso/cohorte al que pertenece el mensaje */
  public String getCourseId() {
    return courseId;
  }

  /** @return id del alumno autor del mensaje */
  public String getUserId() {
    return userId;
  }

  /** @return id o rol de quien resolvió el incidente */
  public String getResolvedBy() {
    return resolvedBy;
  }

  /** @return resultado de la resolución */
  public String getResolution() {
    return resolution;
  }

  /** @return motivo de la resolución */
  public String getResolutionReason() {
    return resolutionReason;
  }

  @Override
  public String toString() {
    return "ModerationResolutionDomainEvent{"
        + "eventId="
        + eventId
        + ", version='"
        + version
        + '\''
        + ", occurredAt="
        + occurredAt
        + ", producer='"
        + producer
        + '\''
        + ", eventType='"
        + eventType
        + '\''
        + ", messageId='"
        + messageId
        + '\''
        + ", incidentId="
        + incidentId
        + ", courseId='"
        + courseId
        + '\''
        + ", userId='"
        + userId
        + '\''
        + ", resolvedBy='"
        + resolvedBy
        + '\''
        + ", resolution='"
        + resolution
        + '\''
        + '}';
  }
}
