package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Proposes an abstract teacher rule and identifies contradictions. */
public interface TeacherRuleProposalPort {
  /**
   * @param request sanitized case and existing rules
   * @return the proposed criterion and conflicting rule identifiers
   */
  Proposal propose(Request request);

  /**
   * Checks an edited criterion against the current approved rules.
   * @param request sanitized source and current approved rules
   * @param criterion teacher-edited abstract criterion
   * @return identifiers of conflicting rules
   */
  List<UUID> contradictions(Request request, String criterion);

  /**
   * @param courseId course owning the case
   * @param teacherId teacher who resolved the case
   * @param sanitizedTranscript already sanitized and budgeted transcript
   * @param scores teacher-confirmed reference scores
   * @param originalScores scores originally proposed by the evaluator
   * @param approvedRules current approved criteria
   */
  record Request(UUID courseId, UUID teacherId, String sanitizedTranscript,
      Map<String, Integer> scores, Map<String, Integer> originalScores,
      List<CourseEvaluatorRulesPort.FrozenRule> approvedRules) {
    /** Defensively copy collections. */
    public Request {
      scores = Map.copyOf(scores);
      originalScores = Map.copyOf(originalScores);
      approvedRules = List.copyOf(approvedRules);
    }
  }

  /**
   * @param criterion abstract criterion, to validate before saving
   * @param dimension optional dimension
   * @param conflicts identifiers of conflicting approved rules
   */
  record Proposal(String criterion, String dimension, List<UUID> conflicts) {
    /** Defensively copy conflict identifiers. */
    public Proposal {
      conflicts = List.copyOf(conflicts);
    }
  }
}
