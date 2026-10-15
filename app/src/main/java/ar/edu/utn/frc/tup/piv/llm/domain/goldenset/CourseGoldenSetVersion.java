package ar.edu.utn.frc.tup.piv.llm.domain.goldenset;

import java.util.List;
import java.util.UUID;

public record CourseGoldenSetVersion(
    UUID id, UUID familyId, int version, String state, UUID basedOnVersionId,
    UUID preparedForRubricVersionId, List<String> preparedDimensionKeys) {

  /** Compatibilidad: callers que no conocen la relación con un pack de rúbrica. */
  public CourseGoldenSetVersion(UUID idParam, UUID familyIdParam, int versionParam, String stateParam,
      UUID basedOnVersionIdParam) {
    this(idParam, familyIdParam, versionParam, stateParam, basedOnVersionIdParam, null, List.of());
  }
}
