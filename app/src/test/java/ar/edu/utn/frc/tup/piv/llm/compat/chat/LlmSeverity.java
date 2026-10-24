package ar.edu.utn.frc.tup.piv.llm.compat.chat;

/**
 * Severity level assigned by the LLM moderation service.
 *
 * <p>Maps directly to the {@code severity} field of the moderation decision.
 * {@code LOW} never results in a block; {@code MEDIUM} and {@code HIGH} always
 * block the message. Severity is {@code null} when the decision is
 * {@link LlmDecision#PENDING}.
 */
public enum LlmSeverity {

    /**
     * No clear violation or below the MEDIUM threshold.
     * Always paired with {@link LlmDecision#ALLOW}.
     */
    LOW,

    /**
     * Insult, harassment or sexual content directed at someone.
     * Always paired with {@link LlmDecision#BLOCK}.
     */
    MEDIUM,

    /**
     * Threat (including veiled), coercion, doxxing, self-harm, hate speech
     * or serious violence. Always paired with {@link LlmDecision#BLOCK} and
     * triggers an immediate alert to the docente and ADMIN.
     */
    HIGH
}
