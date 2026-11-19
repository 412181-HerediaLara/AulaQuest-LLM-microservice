package ar.edu.utn.frc.tup.piv.llm.domain.goldenset;

import com.fasterxml.jackson.databind.JsonNode;

// Caso de golden set a agregar: transcripción, enunciado opcional,
// metadatos seguros, autor, y por clave de dimensión la nota de
// referencia y su justificación. scoreSources es la procedencia de cada
// nota (TEACHER, TARGET o MODEL_ACCEPTED); null guarda {}, que se lee
// como docente. rehearsalScores es el ensayo del modelo por dimensión (solo
// comparación, nunca referencia); null si el caso no lo trae.
public record GoldenSetCaseInput(
    JsonNode transcript,
    JsonNode challengeContext,
    JsonNode metadata,
    String author,
    JsonNode referenceScores,
    JsonNode scoreJustifications,
    JsonNode scoreSources,
    JsonNode rehearsalScores,
    JsonNode rehearsalTeam) {

  /** Caso con ensayo anterior, sin detalle de equipo. */
  public GoldenSetCaseInput(JsonNode transcriptParam, JsonNode contextParam, JsonNode metadataParam,
      String authorParam, JsonNode scoresParam, JsonNode justificationsParam, JsonNode sourcesParam,
      JsonNode rehearsalParam) {
    this(transcriptParam, contextParam, metadataParam, authorParam, scoresParam, justificationsParam,
        sourcesParam, rehearsalParam, null);
  }

  /**
   * Caso con procedencia pero sin ensayo.
   * {@inheritDoc}
   */
  public GoldenSetCaseInput(JsonNode transcriptParam, JsonNode contextParam, JsonNode metadataParam,
      String authorParam, JsonNode scoresParam, JsonNode justificationsParam, JsonNode sourcesParam) {
    this(transcriptParam, contextParam, metadataParam, authorParam, scoresParam, justificationsParam,
        sourcesParam, null);
  }

  /**
   * Caso sin procedencia explícita: las llamadas existentes no cambian.
   * {@inheritDoc}
   */
  public GoldenSetCaseInput(JsonNode transcriptParam, JsonNode contextParam, JsonNode metadataParam,
      String authorParam, JsonNode scoresParam, JsonNode justificationsParam) {
    this(transcriptParam, contextParam, metadataParam, authorParam, scoresParam, justificationsParam, null, null);
  }
}
