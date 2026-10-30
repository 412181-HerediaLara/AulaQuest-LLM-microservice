package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.UUID;

/** @param attempt deferred attempt data
 * @param retryCount retries already made
 * @param state current queue state
 * @param leaseId active processing lease, or null
 * @param organizationId organization that owns the attempt */
public record DeferredRetryEntry(
    DeferredRetryAttempt attempt,
    int retryCount,
    String state,
    UUID leaseId,
    UUID organizationId) { }
