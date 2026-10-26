package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ChallengeCalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeOverlay;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Creates and updates challenge-scoped calibration drafts. */
@Service
public final class ChallengeCalibrationService {
  /** Review state assigned to drafts. */
  private static final String REVIEW_REQUIRED = "REVIEW_REQUIRED";
  /** Baseline golden set mode. */
  private static final String INHERITED = "INHERITED";
  /** The challenge uses a Golden Set other than the baseline one. */
  private static final String REPLACED = "REPLACED";
  /** Hierarchy persistence boundary. */
  private final CalibrationHierarchyPort hierarchy;
  /** Immutable skill version lookup. */
  private final SkillVersionPort skills;

  /** Creates the service.
   * @param hierarchyParam hierarchy persistence
   * @param skillsParam skill version lookup */
  public ChallengeCalibrationService(CalibrationHierarchyPort hierarchyParam, SkillVersionPort skillsParam) {
    hierarchy = hierarchyParam;
    skills = skillsParam;
  }

  /** Creates an overlay anchored to a course baseline.
   * @param courseId course partition
   * @param challengeId challenge identifier
   * @param baselineRunId calibration run that supplies the baseline
   * @param caller authenticated actor
   * @return persisted overlay */
  public ChallengeOverlay create(UUID courseId, UUID challengeId, UUID baselineRunId,
      CallerIdentity caller) {
    var existing = hierarchy.findOverlay(courseId, challengeId);
    if (existing.isPresent()) {
      return existing.get();
    }
    var baseline = hierarchy.findBaseline(courseId, baselineRunId)
        .orElseThrow(() -> CatalogCodes.calibrationConflict(CatalogCodes.CALIBRATION_PRECONDITION_REQUIRED, Map.of()));
    return hierarchy.saveOverlay(inheritedOverlay(courseId, challengeId, baseline), caller);
  }

  /** Applies an additive draft update.
   * @param courseId course partition
   * @param challengeId challenge identifier
   * @param request proposed skill, dimension, and Golden Set changes
   * @param caller authenticated actor
   * @return persisted overlay */
  public ChallengeOverlay update(UUID courseId, UUID challengeId, ChallengeCalibrationDraft request,
      CallerIdentity caller) {
    validate(request);
    return hierarchy.saveOverlay(merged(courseId, challengeId, request), caller);
  }

  private void validate(ChallengeCalibrationDraft request) {
    if (request == null) {
      throw CatalogCodes.calibrationConflict(CatalogCodes.CALIBRATION_OVERLAY_INVALID, Map.of());
    }
    if (request.dimensions() != null && request.dimensions().stream().anyMatch(dimension ->
        dimension == null || dimension.key() == null || dimension.key().isBlank()
            || dimension.weight() == null || dimension.weight().signum() < 0)) {
      throw CatalogCodes.calibrationConflict(CatalogCodes.CALIBRATION_OVERLAY_WEIGHT_INVALID, Map.of());
    }
    if (request.skills() != null) {
      for (var skill : request.skills()) {
        if (skill == null || skill.skillVersionId() == null || skill.action() == null
            || !java.util.Set.of("KEEP", "REMOVE", "REPLACE", "ADD").contains(skill.action())
            || ("REPLACE".equals(skill.action()) != (skill.replacesSkillVersionId() != null))
            || skills.findVersion(skill.skillVersionId()).isEmpty()
            || (skill.replacesSkillVersionId() != null
                && skills.findVersion(skill.replacesSkillVersionId()).isEmpty())) {
          throw CatalogCodes.calibrationConflict(CatalogCodes.CALIBRATION_OVERLAY_SKILL_INVALID, Map.of());
        }
      }
    }
  }

  // A new overlay starts inheriting the Golden Set of the course baseline.
  private static ChallengeOverlay inheritedOverlay(UUID courseId, UUID challengeId,
      ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline baseline) {
    return new ChallengeOverlay(UUID.randomUUID(), courseId, challengeId, baseline.id(), REVIEW_REQUIRED,
        1L, INHERITED, java.util.List.of(), java.util.List.of(), baseline.goldenSetVersionId());
  }

  // Merges a draft over the stored overlay; omitted sections are kept as is.
  private ChallengeOverlay merged(UUID courseId, UUID challengeId, ChallengeCalibrationDraft request) {
    var current = hierarchy.findOverlay(courseId, challengeId)
        .orElseThrow(() -> CatalogCodes.calibrationConflict(CatalogCodes.CALIBRATION_DRAFT_EXPIRED, Map.of()));
    var skillOverlays = request.skills() == null ? current.skills() : request.skills().stream()
        .map(skill -> new ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationSkillOverlay(
            skill.skillVersionId(), skill.action(), skill.replacesSkillVersionId()))
        .toList();
    var dimensions = request.dimensions() == null ? current.dimensions() : request.dimensions().stream()
        .map(dimension -> new ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDimensionOverride(
            dimension.key(), dimension.weight()))
        .toList();
    UUID goldenSet = current.goldenSetVersionId();
    String mode = current.goldenSetMode();
    if (request.goldenSetVersionId() != null) {
      if (!hierarchy.isPublishedCourseGoldenSet(courseId, request.goldenSetVersionId())) {
        throw CatalogCodes.calibrationConflict(CatalogCodes.CALIBRATION_GOLDEN_SET_NOT_AVAILABLE, Map.of());
      }
      goldenSet = request.goldenSetVersionId();
      mode = goldenSet.equals(hierarchy.findBaselineGoldenSet(courseId, current.baselineId()).orElse(null))
          ? INHERITED : REPLACED;
    }
    return new ChallengeOverlay(current.id(), courseId, challengeId, current.baselineId(), REVIEW_REQUIRED,
        current.revision() + 1, mode, skillOverlays, dimensions, goldenSet);
  }
}
