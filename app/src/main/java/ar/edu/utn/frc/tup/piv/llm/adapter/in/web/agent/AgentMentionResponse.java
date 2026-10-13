package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Respuesta a la mención del agente con citas y estado (HU LLM-S18-H01 · T1).
 * @param replyText texto de la respuesta generada por el agente.
 * @param citations fuentes RAG citadas; nunca {@code null} (se normaliza)
 * @param status estado del procesamiento de la mención. */
public record AgentMentionResponse(
    @JsonProperty("reply_text") String replyText,
    List<MentionCitationDto> citations,
    String status) {
  /** Normaliza {@code citations} nulo a lista vacía. */
  public AgentMentionResponse {
    if (citations == null) {
      citations = List.of();
    }
  }
}
