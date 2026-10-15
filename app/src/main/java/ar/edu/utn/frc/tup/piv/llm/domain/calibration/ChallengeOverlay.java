package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import java.util.Objects;
import java.util.List;
import java.util.UUID;

public record ChallengeOverlay(UUID id, UUID courseId, UUID challengeId, UUID baselineId,
    String state, long revision, String goldenSetMode, List<CalibrationSkillOverlay> skills,
    List<CalibrationDimensionOverride> dimensions, UUID goldenSetVersionId) {
  /** Positive revision lower bound. */
  private static final long MIN_REVISION = 1L;
  /** Validates identity references and revision. */
  public ChallengeOverlay {
    Objects.requireNonNull(id); Objects.requireNonNull(courseId); Objects.requireNonNull(challengeId);
    Objects.requireNonNull(baselineId); Objects.requireNonNull(state); Objects.requireNonNull(goldenSetMode);
    if (revision < MIN_REVISION) {
      throw new IllegalArgumentException("revision must be positive");
    }
  }

  /** Creates an overlay without additive draft payload. */
  public ChallengeOverlay(UUID idParam, UUID courseIdParam, UUID challengeIdParam, UUID baselineIdParam,
      String stateParam, long revisionParam, String goldenSetModeParam) {
    this(idParam, courseIdParam, challengeIdParam, baselineIdParam, stateParam, revisionParam, goldenSetModeParam,
        List.of(), List.of(), null);
  }
}
