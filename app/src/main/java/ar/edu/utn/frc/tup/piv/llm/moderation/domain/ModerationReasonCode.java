package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Códigos estándar de razón de moderación según contrato y especificación
 * RF-CHT-10. */
public final class ModerationReasonCode {

  /** El mensaje no disparó ningún detector. */
  public static final String CLEAN = "CLEAN";
  /** El mensaje fue rechazado por el detector de spam. */
  public static final String SPAM = "SPAM";
  /** El mensaje fue rechazado por el detector de lenguaje ofensivo. */
  public static final String OFFENSIVE = "OFFENSIVE";
  /** El mensaje fue rechazado por el detector de código ofuscado. */
  public static final String CODE_OBFUSCATION = "CODE_OBFUSCATION";
  /** El mensaje fue rechazado por el clasificador contextual (LLM). */
  public static final String CONTEXTUAL_BLOCK = "CONTEXTUAL_BLOCK";
  /** El motor determinista no estuvo disponible para evaluar el mensaje. */
  public static final String ENGINE_UNAVAILABLE = "ENGINE_UNAVAILABLE";
  /** La evaluación del mensaje superó el timeout configurado. */
  public static final String TIMEOUT = "TIMEOUT";
  /** El mensaje quedó pendiente de revisión manual. */
  public static final String NEEDS_REVIEW = "NEEDS_REVIEW";
  /** El clasificador contextual (LLM) no estuvo disponible para evaluar el
   * mensaje. */
  public static final String CONTEXTUAL_UNAVAILABLE = "CONTEXTUAL_UNAVAILABLE";
  /** Ni el motor determinista ni el clasificador contextual estuvieron
   * disponibles. */
  public static final String FULL_ENGINE_UNAVAILABLE = "FULL_ENGINE_UNAVAILABLE";

  private ModerationReasonCode() { }
}
