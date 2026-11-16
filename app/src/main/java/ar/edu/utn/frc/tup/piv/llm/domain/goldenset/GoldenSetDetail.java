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

  // Caso de una versión con todo lo que se edita en él. Los campos que
  // siguen a referenceScores quedan nulos en las lecturas que no los traen.
  // scoreSources: procedencia por dimensión (TEACHER, TARGET o MODEL_ACCEPTED).
  public record CaseItem(UUID id, int order, JsonNode transcript, JsonNode referenceScores,
      JsonNode challengeContext, JsonNode metadata, String author, String reviewState,
      JsonNode scoreJustifications, JsonNode scoreSources) {

    /** Compatibilidad: lecturas que no traen la procedencia de las notas.
     * @param idParam caso
     * @param orderParam posición en la versión
     * @param transcriptParam conversación anonimizada
     * @param referenceScoresParam puntaje humano por dimensión
     * @param challengeContextParam contexto del desafío
     * @param metadataParam metadatos seguros
     * @param authorParam autor
     * @param reviewStateParam estado de revisión
     * @param scoreJustificationsParam justificación por dimensión */
    public CaseItem(UUID idParam, int orderParam, JsonNode transcriptParam,
        JsonNode referenceScoresParam, JsonNode challengeContextParam, JsonNode metadataParam,
        String authorParam, String reviewStateParam, JsonNode scoreJustificationsParam) {
      this(idParam, orderParam, transcriptParam, referenceScoresParam, challengeContextParam,
          metadataParam, authorParam, reviewStateParam, scoreJustificationsParam, null);
    }

    /** Compatibilidad: lecturas que solo necesitan la conversación y los puntajes.
     * @param idParam caso
     * @param orderParam posición en la versión
     * @param transcriptParam conversación anonimizada
     * @param referenceScoresParam puntaje humano por dimensión */
    public CaseItem(UUID idParam, int orderParam, JsonNode transcriptParam,
        JsonNode referenceScoresParam) {
      this(idParam, orderParam, transcriptParam, referenceScoresParam, null, null, null, null,
          null, null);
    }
  }
}
