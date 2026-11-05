package ar.edu.utn.frc.tup.piv.llm.domain.goldenset;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record CourseGoldenSetView(
    UUID id,
    UUID familyId,
    String name,
    int version,
    String state,
    UUID basedOnVersionId,
    List<GoldenSetCaseSummary> cases,
    OffsetDateTime createdAt,
    UUID createdByUserId,
    UUID preparedForRubricVersionId,
    List<String> preparedDimensionKeys) {

  /** Compatibilidad: callers sin fecha, autor ni pack preparado. */
  public CourseGoldenSetView(UUID idParam, UUID familyIdParam, String nameParam, int versionParam,
      String stateParam, UUID basedOnVersionIdParam, List<GoldenSetCaseSummary> casesParam) {
    this(idParam, familyIdParam, nameParam, versionParam, stateParam, basedOnVersionIdParam,
        casesParam, null, null, null, null);
  }
}
