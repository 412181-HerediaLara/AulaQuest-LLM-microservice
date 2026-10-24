package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Append-only recording and scoped reading of calibration audit events. */
public interface CalibrationAuditPort {
  /** Minimum supported audit event schema version. */
  int MIN_EVENT_VERSION = 1;

  /** @param event safe audit event to append */
  void append(AuditEvent event);

  /** @param courseId academic course/cohort scope
   * @param query paging and optional filters
   * @return a page of audit events for the course
   */
  AuditPage findByCourse(UUID courseId, AuditQuery query);

  /** @param query paging and optional filters
   * @return a page of all calibration audit events
   */
  AuditPage findAll(AuditQuery query);

  /** @param runId corrida institucional
   * @return el último rastro del evaluador (activado, reasignado o fallido) que dejó
   *     esa corrida, si la hubo */
  Optional<AuditEvent> lastEvaluatorPromotion(UUID runId);

  /** Safe audit event envelope.
   * @param eventId event identifier
   * @param metadata scoped actor, action, correlation and integrity details
   */
  record AuditEvent(UUID eventId, AuditMetadata metadata) { }

  /** @param scope academic resource scope
   * @param actor actor identifier and role
   * @param action action and reason codes
   * @param correlation request and trace identifiers
   * @param evidence version, digest, safe details and timestamp
   */
  record AuditMetadata(
      AuditScope scope,
      AuditActor actor,
      AuditAction action,
      AuditCorrelation correlation,
      AuditEvidence evidence) {
    /** Copies the safe details to an immutable map. */
    public AuditMetadata {
      if (evidence == null) {
        throw new IllegalArgumentException("Audit evidence is required");
      }
      if (evidence.integrity().eventVersion() < MIN_EVENT_VERSION) {
        throw new IllegalArgumentException("Audit event version must be positive");
      }
    }
  }

  /** Audit evidence and safe details.
   * @param integrity event version and optional content digest
   * @param safeDetails identifiers and codes only
   * @param occurredAt event timestamp
   */
  record AuditEvidence(
      AuditIntegrity integrity, Map<String, String> safeDetails, Instant occurredAt) {
    /** Copies safe details to an immutable map. */
    public AuditEvidence {
      safeDetails = Map.copyOf(safeDetails);
    }
  }

  /** Academic resource identifiers.
   * @param courseId course/cohort scope
   * @param challengeId optional challenge scope
   * @param calibrationRunId optional run scope
   */
  record AuditScope(UUID courseId, UUID challengeId, UUID calibrationRunId) { }

  /** Actor identity.
   * @param actorId actor identifier
   * @param actorRole effective actor role
   */
  record AuditActor(UUID actorId, String actorRole) { }

  /** Stable audit classification.
   * @param action stable action code
   * @param reasonCode stable reason code
   */
  record AuditAction(String action, String reasonCode) { }

  /** Request and distributed trace correlation.
   * @param requestId request identifier
   * @param traceparent W3C trace context
   */
  record AuditCorrelation(String requestId, String traceparent) { }

  /** Audit schema and payload integrity metadata.
   * @param eventVersion schema version
   * @param payloadSha256 optional payload digest
   */
  record AuditIntegrity(int eventVersion, String payloadSha256) { }

  /** Query range and page coordinates.
   * @param from inclusive start timestamp
   * @param to exclusive end timestamp
   * @param action optional action code filter
   * @param page zero-based page index
   * @param size maximum page size
   */
  record AuditQuery(Instant from, Instant to, String action, int page, int size) {
    /** Validates page coordinates and time range.
     */
    public AuditQuery {
      if (page < 0 || size < 1) {
        throw new IllegalArgumentException("Audit page must be non-negative and size must be positive");
      }
      if (from != null && to != null && to.isBefore(from)) {
        throw new IllegalArgumentException("Audit time range is invalid");
      }
    }
  }

  /** Page of audit events.
   * @param events safe audit event metadata
   * @param page zero-based page index
   * @param size maximum page size
   * @param totalElements total number of matching events
   */
  record AuditPage(List<AuditEvent> events, int page, int size, long totalElements) {
    /** Copies event results and validates page metadata.
     */
    public AuditPage {
      events = List.copyOf(events);
      if (page < 0 || size < 1 || totalElements < 0) {
        throw new IllegalArgumentException("Audit page metadata is invalid");
      }
    }
  }
}
