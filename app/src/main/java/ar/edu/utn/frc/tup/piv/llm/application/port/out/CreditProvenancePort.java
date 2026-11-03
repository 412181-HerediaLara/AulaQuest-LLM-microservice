package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Internal checkpoint and consistent provenance reads; no authorization boundary. */
public interface CreditProvenancePort {
  /** @param checkpoint authorized, correlated cutover; never called by GET */
  void checkpoint(Checkpoint checkpoint);

  /** @param scope previously authorized organization and cohort
   * @return positions from one database snapshot, without credential details */
  List<Position> positions(Scope scope);

  /** @param organizationId verified owner
   * @param courseCohortId cohort */
  record Scope(UUID organizationId, UUID courseCohortId) {
    /** Rejects incomplete tenant context. */
    public Scope {
      Objects.requireNonNull(organizationId, "organizationId");
      Objects.requireNonNull(courseCohortId, "courseCohortId");
    }
  }

  /** @param scope verified organization and cohort
   * @param evidenceReference approved cutover reference
   * @param requestId correlation
   * @param traceparent W3C trace */
  record Checkpoint(Scope scope, String evidenceReference, String requestId, String traceparent) {
    /** Database reference and correlation bound. */
    private static final int MAX_REFERENCE_LENGTH = 200;

    /** Rejects absent evidence and correlation before persistence. */
    public Checkpoint {
      Objects.requireNonNull(scope, "scope");
      if (evidenceReference == null || evidenceReference.isBlank() || evidenceReference.length() > MAX_REFERENCE_LENGTH
          || requestId == null || requestId.isBlank() || requestId.length() > MAX_REFERENCE_LENGTH
          || traceparent == null || !traceparent.matches("00-(?!0{32})[0-9a-f]{32}-(?!0{16})[0-9a-f]{16}-[0-9a-f]{2}")) {
        throw new IllegalArgumentException("Checkpoint requires evidence and valid correlation");
      }
    }
  }

  /** @param identity non-secret identity and location
   * @param fundingUsd authorized funding at this location
   * @param allocatedUsd canonical allocation
   * @param consumedUsd canonical consumption
   * @param reservedUsd canonical financial reservations */
  record Position(Identity identity, BigDecimal fundingUsd, BigDecimal allocatedUsd,
      BigDecimal consumedUsd, BigDecimal reservedUsd) { }

  /** @param lotId durable lot
   * @param sourceId durable source
   * @param studentId student, null for course
   * @param acquisition acquisition independently of funding
   * @param backing backing state
   * @param fifoAt original age */
  record Identity(UUID lotId, UUID sourceId, UUID studentId, String acquisition, String backing, Instant fifoAt) { }
}
