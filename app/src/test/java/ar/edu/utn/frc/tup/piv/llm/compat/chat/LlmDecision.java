package ar.edu.utn.frc.tup.piv.llm.compat.chat;

/**
 * Decision returned by the LLM moderation service for a candidate message.
 *
 * <p>Maps directly to the {@code decision} field of
 * {@code POST /api/llm/moderation/v1/decisions}.
 */
public enum LlmDecision {

    /** Message is safe; chat may publish it. */
    ALLOW,

    /** Message violates community rules; chat must not publish it. */
    BLOCK,

    /**
     * No provider could evaluate the message within the time budget.
     * Chat retains the message as pending and waits for the Kafka
     * {@code MODERATION_DECISION_RESOLVED} or
     * {@code MODERATION_DECISION_EXPIRED} event.
     */
    PENDING
}
