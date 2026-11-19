package ar.edu.utn.frc.tup.piv.llm.domain.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetLevelCoverage;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;

// levelCoverage: cobertura frente a la rúbrica (decisión 13).
// Nula si la lectura no la calculó.
public record GoldenSetDetail(
    UUID id,
    UUID familyId,
    String name,
    int version,
    String state,
    UUID basedOnVersionId,
    List<CaseItem> cases,
    UUID preparedForRubricVersionId,
    List<String> preparedDimensionKeys,
    GoldenSetLevelCoverage.Report levelCoverage) {

  /** Compatibilidad: callers que no conocen la relación con un pack de rúbrica.
   * @param casesParam casos del golden set
   */
  public GoldenSetDetail(UUID idParam, UUID familyIdParam, String nameParam, int versionParam,
      String stateParam, UUID basedOnVersionIdParam, List<CaseItem> casesParam) {
    this(idParam, familyIdParam, nameParam, versionParam, stateParam, basedOnVersionIdParam, casesParam,
        null, List.of(), null);
  }

  /** @param report cobertura de niveles calculada para esta lectura
   * @return el mismo detalle con esa cobertura */
  public GoldenSetDetail withLevelCoverage(GoldenSetLevelCoverage.Report report) {
    return new GoldenSetDetail(id, familyId, name, version, state, basedOnVersionId, cases,
        preparedForRubricVersionId, preparedDimensionKeys, report);
  }

  // Caso de una versión con todo lo que se edita en él. Los campos que
  // siguen a referenceScores quedan nulos en las lecturas que no los traen.
  // scoreSources: procedencia por dimensión (TEACHER, TARGET o MODEL_ACCEPTED).
  // rehearsalScores: ensayo del modelo por dimensión, o null si el caso no lo tiene.
  public record CaseItem(UUID id, int order, JsonNode transcript, JsonNode referenceScores,
      JsonNode challengeContext, JsonNode metadata, String author, String reviewState,
      JsonNode scoreJustifications, JsonNode scoreSources, JsonNode rehearsalScores, JsonNode rehearsalTeam) {

    /** Lectura anterior sin detalle de equipo. */
    public CaseItem(UUID idParam, int orderParam, JsonNode transcriptParam, JsonNode referenceScoresParam,
        JsonNode contextParam, JsonNode metadataParam, String authorParam, String stateParam,
        JsonNode justificationsParam, JsonNode sourcesParam, JsonNode rehearsalParam) {
      this(idParam, orderParam, transcriptParam, referenceScoresParam, contextParam, metadataParam,
          authorParam, stateParam, justificationsParam, sourcesParam, rehearsalParam, null);
    }

    /** Compatibilidad: lecturas que solo necesitan la conversación y los puntajes.
     * @param idParam caso
     * @param orderParam posición en la versión
     * @param transcriptParam conversación anonimizada
     * @param referenceScoresParam puntaje humano por dimensión */
    public CaseItem(UUID idParam, int orderParam, JsonNode transcriptParam,
        JsonNode referenceScoresParam) {
      this(idParam, orderParam, transcriptParam, referenceScoresParam, null, null, null, null,
          null, null, null);
    }
  }
}
