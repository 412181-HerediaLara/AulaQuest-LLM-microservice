package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

/** Por dónde llegó la mención al agente (V179, columna {@code source}). */
public enum MentionSource {
  /** {@code POST /v1/agent/mentions} desde chat, síncrono (histórico). */
  CHAT_HTTP("chat_http"),
  /** {@code CHAT_AGENT_MENTIONED} en {@code chat.events}. */
  CHAT_EVENT("chat_event"),
  /** {@code COMMUNITY_AGENT_MENTIONED} en {@code community.events}. */
  COMMUNITY_EVENT("community_event");

  /** Valor guardado en {@code agent_mentions.source}. */
  private final String column;

  MentionSource(String columnParam) {
    this.column = columnParam;
  }

  /** @return valor guardado en {@code agent_mentions.source} */
  public String storedValue() {
    return column;
  }
}
