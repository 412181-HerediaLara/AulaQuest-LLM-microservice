package ar.edu.utn.frc.tup.piv.llm.compat.chat;

/**
 * Content category assigned by the LLM moderation service on a BLOCK decision.
 *
 * <p>Informational only — displayed in the docente and ADMIN panel.
 * Never shown to the student emitter.
 * Null when the decision is {@link LlmDecision#ALLOW} or
 * {@link LlmDecision#PENDING}.
 */
public enum LlmCategory {

    /** Insults and hate or discriminatory speech. */
    OFFENSIVE,

    /** Directed harassment, stalking or doxxing. */
    HARASSMENT,

    /** Threats (including veiled) and coercion. */
    THREAT,

    /** Sexual content or sexual harassment. */
    SEXUAL,

    /** Explicit violence. */
    VIOLENCE,

    /** Self-harm or suicide content. Docente must be notified. */
    SELF_HARM,

    /** Provider flagged the message without a recognisable category. */
    OTHER
}
