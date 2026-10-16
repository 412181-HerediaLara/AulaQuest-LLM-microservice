package ar.edu.utn.frc.tup.piv.llm.application.requiredresource;

import java.util.UUID;

/** Single durable reservation of source event identifiers. */
public interface RequiredResourceDeduplicationPort {
  /** Reserves an event id before its effect is applied.
   * @param eventId event identity
   * @param eventType source event type used as deduplication metadata
   * @return true when the event id was new and stayed reserved */
  boolean reserve(UUID eventId, String eventType);
}
