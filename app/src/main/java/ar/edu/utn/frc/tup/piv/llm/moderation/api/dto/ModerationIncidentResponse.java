package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Respuesta HTTP inmutable del listado de incidentes. */
public final class ModerationIncidentResponse {
  /** Identidad del incidente. */
  private final Identity identity;
  /** Detección y fecha del incidente. */
  private final Detection detection;
  /** Apelación y estado del incidente. */
  private final State state;

  /** Identidad y pertenencia del incidente.
   * @param incidentId identificador único
   * @param courseId curso/cohorte propietario */
  public record Identity(
      @JsonProperty("incident_id") UUID incidentId, @JsonProperty("course_id") String courseId) { }

  /** Datos de detección y creación.
   * @param messagePreview vista previa recortada
   * @param reasonCode código de motivo
   * @param decision decisión asociada
   * @param createdAt momento de creación */
  public record Detection(
      @JsonProperty("message_preview") String messagePreview,
      @JsonProperty("reason_code") String reasonCode,
      String decision,
      @JsonProperty("created_at") OffsetDateTime createdAt) { }

  /** Datos de apelación y estado.
   * @param hasAppeal indica si existe apelación
   * @param appealReason motivo de la apelación
   * @param status estado del incidente */
  public record State(
      @JsonProperty("has_appeal") boolean hasAppeal,
      @JsonProperty("appeal_reason") String appealReason,
      String status) { }

  /** Construye la respuesta agrupando sus datos semánticos.
   * @param identityParam identidad y curso
   * @param detectionParam detección y fecha
   * @param stateParam apelación y estado */
  public ModerationIncidentResponse(
      Identity identityParam, Detection detectionParam, State stateParam) {
    this.identity = identityParam;
    this.detection = detectionParam;
    this.state = stateParam;
  }

  /** @return identificador único */
  @JsonProperty("incident_id")
  public UUID incidentId() {
    return identity.incidentId();
  }

  /** @return vista previa recortada */
  @JsonProperty("message_preview")
  public String messagePreview() {
    return detection.messagePreview();
  }

  /** @return código de motivo */
  @JsonProperty("reason_code")
  public String reasonCode() {
    return detection.reasonCode();
  }

  /** @return decisión asociada */
  @JsonProperty("decision")
  public String decision() {
    return detection.decision();
  }

  /** @return momento de creación */
  @JsonProperty("created_at")
  public OffsetDateTime createdAt() {
    return detection.createdAt();
  }

  /** @return si existe apelación */
  @JsonProperty("has_appeal")
  public boolean hasAppeal() {
    return state.hasAppeal();
  }

  /** @return motivo de la apelación */
  @JsonProperty("appeal_reason")
  public String appealReason() {
    return state.appealReason();
  }

  /** @return curso/cohorte propietario */
  @JsonProperty("course_id")
  public String courseId() {
    return identity.courseId();
  }

  /** @return estado del incidente */
  @JsonProperty("status")
  public String status() {
    return state.status();
  }
}
