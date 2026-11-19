package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Resolved cases available to the next course calibration. */
public interface VerificationCandidatesPort {
  /**
   * Saves a reference to a teacher-resolved doubt, without copying its transcript.
   * @param organizationId owning organization
   * @param courseId owning course
   * @param attemptId resolved attempt
   * @return true when a new candidate was created
   */
  boolean recordResolved(UUID organizationId, UUID courseId, UUID attemptId);

  /** @param organizationId owning organization
   * @param courseId owning course
   * @param attemptId candidate attempt
   * @return sanitized, bounded source or empty when unavailable */
  Optional<JsonNode> sanitizedTranscript(UUID organizationId, UUID courseId, UUID attemptId);

  /**
   * Reads case references within one course and organization. Consumers must
   * sanitize and budget the source transcript before invoking a model.
   *
   * @param organizationId owning organization
   * @param courseId owning course
   * @return candidates ordered newest first, including invalid candidates
   */
  List<Candidate> forCourse(UUID organizationId, UUID courseId);

  /**
   * @param attemptId original resolved doubt
   * @param evaluationId source evaluation holding the transcript
   * @param scores teacher-approved per-dimension scores
   * @param resolvedAt resolution time
   * @param transcriptAvailable whether the source transcript exists
   */
  record Candidate(UUID attemptId, UUID evaluationId, Map<String, Integer> scores,
      Instant resolvedAt, boolean transcriptAvailable) {
    /** Copy the score map so callers cannot change the reference grade. */
    public Candidate {
      scores = Map.copyOf(scores);
    }
  }
}
