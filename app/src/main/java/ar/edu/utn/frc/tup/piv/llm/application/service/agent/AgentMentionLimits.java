package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

/** Topes del contrato de menciones al agente (AsyncAPI 9.19.0), en un solo
 * lugar para que el parser del evento, el prompt y el resultado publicado no
 * deriven entre sí. */
public final class AgentMentionLimits {
  /** Tope del texto de la mención. */
  public static final int TEXT_MAX_CHARS = 4000;
  /** Tope de cada texto de fondo (título del hilo y mensaje respondido). */
  public static final int BACKGROUND_MAX_CHARS = 2000;
  /** Tope de cada mensaje previo del hilo. */
  public static final int MESSAGE_MAX_CHARS = 1000;
  /** Tope de mensajes previos que llegan al prompt. */
  public static final int MAX_MESSAGES = 10;
  /** Tope de {@code context_id}; coincide con {@code agent_mentions.context_id}. */
  public static final int CONTEXT_ID_MAX_CHARS = 128;
  /** Tope del {@code message_id} que disparó la mención (VARCHAR(128) en V179). */
  public static final int TRIGGER_MESSAGE_ID_MAX_CHARS = 128;
  /** Tope de {@code sender_role}; coincide con {@code agent_mentions.sender_role}. */
  public static final int SENDER_ROLE_MAX_CHARS = 32;
  /** Tope del extracto de cada cita publicado en {@code AGENT_MENTION_RESOLVED}. */
  public static final int EXCERPT_MAX_CHARS = 300;
  /** Tope del texto de respuesta publicado en {@code AGENT_MENTION_RESOLVED}. */
  public static final int REPLY_TEXT_MAX_CHARS = 2000;
  /** Largo de la respuesta del agente: se lee en un chat o en una nota, y una
   * respuesta larga además repite palabras comunes hasta parecer spam a la
   * moderación (más de 8 veces la misma palabra). */
  public static final int ANSWER_MAX_CHARS = 600;
  /** Tope de caracteres de una respuesta del chat 1 a 1 con un alumno: es
   * privado, así que puede explicar más que en el canal. */
  public static final int CHAT_ANSWER_MAX_CHARS = 1200;
  /** Tope de caracteres de una pregunta del chat 1 a 1. */
  public static final int CHAT_QUESTION_MAX_CHARS = 2000;
  /** Tope de fuentes que el alumno elige para una pregunta del chat 1 a 1.
   * El listado de fuentes no tiene tope: para "todas" el cliente omite el
   * campo, así que esto solo acota el tamaño del pedido. */
  public static final int CHAT_MAX_SOURCES = 1000;

  private AgentMentionLimits() { }
}
