package ar.edu.utn.frc.tup.piv.llm.domain.goldenset;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Caso de golden set a agregar.
 *
 * @param transcript transcripción del caso
 * @param challengeContext enunciado del desafío para el caso, o {@code null}
 * @param metadata metadatos seguros del caso
 * @param author autor del caso
 * @param referenceScores nota de referencia por clave de dimensión
 * @param scoreJustifications justificación por clave de dimensión
 * @param scoreSources procedencia de cada nota por clave ({@code TEACHER}, {@code TARGET} o
 *     {@code MODEL_ACCEPTED}); {@code null} guarda {@code {}}, que se lee como docente
 */
public record GoldenSetCaseInput(
    JsonNode transcript,
    JsonNode challengeContext,
    JsonNode metadata,
    String author,
    JsonNode referenceScores,
    JsonNode scoreJustifications,
    JsonNode scoreSources) {

  /**
   * Caso sin procedencia explícita: las llamadas existentes no cambian.
   *
   * @param transcript transcripción del caso
   * @param challengeContext enunciado del desafío, o {@code null}
   * @param metadata metadatos seguros
   * @param author autor del caso
   * @param referenceScores notas de referencia
   * @param scoreJustifications justificaciones
   */
  public GoldenSetCaseInput(JsonNode transcript, JsonNode challengeContext, JsonNode metadata, String author,
      JsonNode referenceScores, JsonNode scoreJustifications) {
    this(transcript, challengeContext, metadata, author, referenceScores, scoreJustifications, null);
  }
}
