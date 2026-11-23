package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Interpreta respuestas de chat y conserva uso y fingerprint del proveedor. */
final class OpenAiCompatibleResponseParser {
  /** JSON configurado por la aplicación. */
  private final ObjectMapper json;

  OpenAiCompatibleResponseParser(ObjectMapper jsonMapper) {
    this.json = jsonMapper;
  }

  ProviderReply parse(String body) throws JsonProcessingException {
    return parse(body, null);
  }

  ProviderReply parse(String body, ToolCallNormalizer normalizer) throws JsonProcessingException {
    return ChatReplyMapper.map(json.readTree(body), normalizer);
  }
}
