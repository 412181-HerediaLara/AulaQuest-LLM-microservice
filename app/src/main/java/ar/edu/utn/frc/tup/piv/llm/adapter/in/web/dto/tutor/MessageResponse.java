package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.tutor;

import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** DTO de frontera HTTP para {@link Message}: mantiene el mismo cable aplanado
 * que el dominio exponía (core + auditoría + ejecución) pero en snake_case, sin
 * filtrar el tipo de {@code domain}.
 * @param id identificador del mensaje
 * @param conversationId conversación a la que pertenece
 * @param rol emisor del turno
 * @param contenido texto del mensaje
 * @param timestamp instante del turno
 * @param attemptId intento asociado
 * @param traceId identificador de traza
 * @param origen origen de la respuesta
 * @param modelo modelo que generó la respuesta
 * @param promptVersion versión de la plantilla de prompt
 * @param latenciaMs latencia del modelo en milisegundos
 * @param motivoIncidente motivo del incidente o bloqueo */
public record MessageResponse(
    UUID id,
    @JsonProperty("conversation_id") UUID conversationId,
    String rol,
    String contenido,
    OffsetDateTime timestamp,
    @JsonProperty("attempt_id") UUID attemptId,
    @JsonProperty("trace_id") String traceId,
    String origen,
    String modelo,
    @JsonProperty("prompt_version") String promptVersion,
    @JsonProperty("latencia_ms") Long latenciaMs,
    @JsonProperty("motivo_incidente") String motivoIncidente) {

  /** @param message mensaje de dominio
   * @return el DTO de frontera equivalente */
  public static MessageResponse from(Message message) {
    return new MessageResponse(
        message.id(),
        message.conversationId(),
        message.rol(),
        message.contenido(),
        message.timestamp(),
        message.attemptId(),
        message.traceId(),
        message.origen(),
        message.modelo(),
        message.promptVersion(),
        message.latenciaMs(),
        message.motivoIncidente());
  }

  /** @param messages mensajes de dominio
   * @return los DTO de frontera equivalentes */
  public static List<MessageResponse> from(List<Message> messages) {
    return messages.stream().map(MessageResponse::from).toList();
  }
}
