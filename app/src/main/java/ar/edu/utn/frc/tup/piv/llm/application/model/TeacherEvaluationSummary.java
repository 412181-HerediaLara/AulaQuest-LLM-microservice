package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** @param attemptId intento evaluado
 * @param learnerId alumno dueño del intento
 * @param state publicado o diferido
 * @param evaluatedAt momento de la evaluación o diferimiento
 * @param outcome nota, confianza y señales de revisión
 * @param deferral reintentos y motivo (vacío si está publicado) */
public record TeacherEvaluationSummary(
    UUID attemptId,
    UUID learnerId,
    TeacherEvaluationState state,
    Instant evaluatedAt,
    Outcome outcome,
    Deferral deferral) {

  /** @param score puntaje 0-100, {@code null} si no hay nota
   * @param confidence confianza 0-1, {@code null} si no hay nota
   * @param reviewSignals señales de intento de influir en la nota (US #5002)
   * @param aiDoubt duda de la IA sobre la nota, o {@code null}
   * @param uncalibrated nota sin calibración del curso que la respalde */
  public record Outcome(
      Integer score,
      BigDecimal confidence,
      List<String> reviewSignals,
      AiDoubtView aiDoubt,
      boolean uncalibrated) {
    /** Copia defensiva de las señales. */
    public Outcome {
      reviewSignals = List.copyOf(reviewSignals);
    }

    /** Resultado sin duda de la IA.
     * @param scoreParam puntaje 0-100, {@code null} si no hay nota
     * @param confidenceParam confianza 0-1, {@code null} si no hay nota
     * @param signalsParam señales de revisión, vacío si no hay */
    public Outcome(Integer scoreParam, BigDecimal confidenceParam, List<String> signalsParam) {
      this(scoreParam, confidenceParam, signalsParam, null, false);
    }

    /** Resultado sin la marca de calibración.
     * @param scoreParam puntaje 0-100, {@code null} si no hay nota
     * @param confidenceParam confianza 0-1, {@code null} si no hay nota
     * @param signalsParam señales de revisión, vacío si no hay
     * @param doubtParam duda de la IA, o {@code null} */
    public Outcome(Integer scoreParam, BigDecimal confidenceParam, List<String> signalsParam,
        AiDoubtView doubtParam) {
      this(scoreParam, confidenceParam, signalsParam, doubtParam, false);
    }
  }

  /** @param doubt duda de la IA sobre la nota, o {@code null}
   * @return la misma fila con esa duda */
  public TeacherEvaluationSummary withAiDoubt(AiDoubtView doubt) {
    var current = outcome;
    return new TeacherEvaluationSummary(
        attemptId,
        learnerId,
        state,
        evaluatedAt,
        new Outcome(current.score(), current.confidence(), current.reviewSignals(), doubt, current.uncalibrated()),
        deferral);
  }

  /** @param retryCount reintentos realizados, {@code null} si está publicado
   * @param lastReason último motivo de diferimiento, {@code null} si está publicado */
  public record Deferral(Integer retryCount, String lastReason) { }
}
