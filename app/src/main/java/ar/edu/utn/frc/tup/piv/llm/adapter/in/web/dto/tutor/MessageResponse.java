package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.tutor;

import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

// DTO de frontera HTTP de Message; cable aplanado en snake_case.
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
