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

  /** Caso de una versión, con todo lo que se edita en él.
   * @param id caso
   * @param order posición en la versión
   * @param transcript conversación anonimizada
   * @param referenceScores puntaje humano por dimensión
   * @param challengeContext contexto del desafío del caso; nulo si no se leyó
   * @param metadata metadatos seguros del caso; nulo si no se leyó
   * @param author usuario que lo cargó; nulo si no se leyó
   * @param reviewState estado de revisión; nulo si no se leyó
   * @param scoreJustifications justificación por dimensión; nulo si no se leyó */
  public record CaseItem(UUID id, int order, JsonNode transcript, JsonNode referenceScores,
      JsonNode challengeContext, JsonNode metadata, String author, String reviewState,
      JsonNode scoreJustifications) {

    /** Compatibilidad: lecturas que solo necesitan la conversación y los puntajes.
     * @param idParam caso
     * @param orderParam posición en la versión
     * @param transcriptParam conversación anonimizada
     * @param referenceScoresParam puntaje humano por dimensión */
    public CaseItem(UUID idParam, int orderParam, JsonNode transcriptParam,
        JsonNode referenceScoresParam) {
      this(idParam, orderParam, transcriptParam, referenceScoresParam, null, null, null, null,
          null);
    }
  }
}
