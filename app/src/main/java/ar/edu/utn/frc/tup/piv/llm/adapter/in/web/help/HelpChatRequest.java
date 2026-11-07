package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Payload de entrada para interactuar con el chatbot de ayuda.
 *
 * @param sessionId identificador opcional de la sesión activa
 * @param message texto de la consulta del usuario
 */
public record HelpChatRequest(
    @JsonProperty("session_id") UUID sessionId,

    @NotBlank(message = "El mensaje es obligatorio")
    @Size(max = MAX_MESSAGE_LENGTH, message = "El mensaje no puede superar los " + MAX_MESSAGE_LENGTH + " caracteres")
    String message) {

  /** Longitud máxima admitida para un mensaje de usuario en caracteres. */
  public static final int MAX_MESSAGE_LENGTH = 2000;
}
