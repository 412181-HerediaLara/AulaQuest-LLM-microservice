package ar.edu.utn.frc.tup.piv.llm.domain.goldenset;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;

public record GoldenSetDetail(
    UUID id,
    UUID familyId,
    String name,
    int version,
    String state,
    UUID basedOnVersionId,
    List<CaseItem> cases,
    UUID preparedForRubricVersionId,
    List<String> preparedDimensionKeys) {

  /** Compatibilidad: callers que no conocen la relación con un pack de rúbrica.
   * @param casesParam casos del golden set
   */
  public GoldenSetDetail(UUID idParam, UUID familyIdParam, String nameParam, int versionParam,
      String stateParam, UUID basedOnVersionIdParam, List<CaseItem> casesParam) {
    this(idParam, familyIdParam, nameParam, versionParam, stateParam, basedOnVersionIdParam, casesParam,
        null, List.of());
  }

  public record CaseItem(UUID id, int order, JsonNode transcript, JsonNode referenceScores) { }
}
