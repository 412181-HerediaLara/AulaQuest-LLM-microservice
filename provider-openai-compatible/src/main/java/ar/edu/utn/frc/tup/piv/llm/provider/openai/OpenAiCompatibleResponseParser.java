package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Interpreta respuestas de chat y extrae uso y fingerprint del proveedor. */
final class OpenAiCompatibleResponseParser {
  /** JSON parser configurado por la aplicación que contiene el adaptador. */
  private final ObjectMapper json;

  OpenAiCompatibleResponseParser(ObjectMapper jsonMapper) {
    this.json = jsonMapper;
  }

  /** Convierte el cuerpo JSON de una respuesta en el resultado del SPI.
   * @param body cuerpo de respuesta devuelto por el proveedor
   * @return texto generado, uso informado y fingerprint normalizado
   * @throws JsonProcessingException si el cuerpo no es JSON válido */
  ProviderReply parse(String body) throws JsonProcessingException {
    JsonNode response = json.readTree(body);
    String text = response.path("choices").path(0).path("message").path("content").asText("");
    JsonNode usage = response.path("usage");
    String fingerprint = normalized(response.path("system_fingerprint").asText(null));
    return new ProviderReply(text, usage.path("prompt_tokens").asInt(0),
        usage.path("completion_tokens").asInt(0), fingerprint);
  }

  private static String normalized(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
