package ar.edu.utn.frc.tup.piv.llm.application.model;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** @param header identidad y estado del intento
 * @param outcome nota, confianza y traza (nunca el prompt efectivo)
 * @param versions versiones que produjeron la nota
 * @param deferral historial de diferimiento
 * @param transcript página de la transcripción evaluada
 * @param dimensions desglose por dimensión; vacío si no hay nota */
public record TeacherEvaluationDetail(
    Header header,
    Outcome outcome,
    Versions versions,
    Deferral deferral,
    Transcript transcript,
    List<LearnerEvaluation.Dimension> dimensions) {

  /** Copia el desglose para que la vista sea inmutable. */
  public TeacherEvaluationDetail {
    dimensions = List.copyOf(dimensions);
  }

  /** @param attemptId intento evaluado
   * @param courseCohortId cohorte del intento
   * @param learnerId alumno dueño del intento
   * @param state publicado o diferido
   * @param evaluatedAt momento de la evaluación o diferimiento
   * @param evaluatedContentHash hash del contenido evaluado, o null */
  public record Header(
      UUID attemptId,
      UUID courseCohortId,
      UUID learnerId,
      TeacherEvaluationState state,
      Instant evaluatedAt,
      String evaluatedContentHash) { }

  /** @param score puntaje 0-100, {@code null} si no hay nota
   * @param confidence confianza 0-1, {@code null} si no hay nota
   * @param requestId id de pedido de la evaluación
   * @param traceparent contexto W3C de la evaluación
   * @param corrections correcciones docentes, de la más antigua a la más reciente
   * @param review lo que la IA dice de su propia nota */
  public record Outcome(
      Integer score,
      BigDecimal confidence,
      String requestId,
      String traceparent,
      List<EvaluationCorrection> corrections,
      Review review) {

    /** Copia las correcciones para que la vista sea inmutable. */
    public Outcome {
      corrections = List.copyOf(corrections);
    }

    /** Resultado sin correcciones.
     * @param scoreParam puntaje 0-100, {@code null} si no hay nota
     * @param confidenceParam confianza 0-1, {@code null} si no hay nota
     * @param requestParam id de pedido de la evaluación
     * @param traceParam contexto W3C de la evaluación */
    public Outcome(
        Integer scoreParam, BigDecimal confidenceParam, String requestParam, String traceParam) {
      this(scoreParam, confidenceParam, requestParam, traceParam, List.of(), Review.NONE);
    }

    /** Resultado sin duda de la IA.
     * @param scoreParam puntaje 0-100, {@code null} si no hay nota
     * @param confidenceParam confianza 0-1, {@code null} si no hay nota
     * @param requestParam id de pedido de la evaluación
     * @param traceParam contexto W3C de la evaluación
     * @param correctionsParam correcciones docentes */
    public Outcome(
        Integer scoreParam,
        BigDecimal confidenceParam,
        String requestParam,
        String traceParam,
        List<EvaluationCorrection> correctionsParam) {
      this(scoreParam, confidenceParam, requestParam, traceParam, correctionsParam, Review.NONE);
    }

    /** @return duda de la IA sobre la nota, o {@code null} */
    public AiDoubtView aiDoubt() {
      return review.aiDoubt();
    }

    /** @return si la nota salió sin una calibración del curso que la respalde */
    public boolean uncalibrated() {
      return review.uncalibrated();
    }
  }

  /** @param aiDoubt duda de la IA sobre la nota, o {@code null}
   * @param uncalibrated sin calibración del curso que la respalde */
  public record Review(AiDoubtView aiDoubt, boolean uncalibrated) {
    /** Sin duda y con calibración. */
    public static final Review NONE = new Review(null, false);
  }

  /** @param doubt duda de la IA sobre la nota, o {@code null}
   * @return el mismo detalle con esa duda */
  public TeacherEvaluationDetail withAiDoubt(AiDoubtView doubt) {
    var current = outcome;
    return new TeacherEvaluationDetail(
        header,
        new Outcome(
            current.score(),
            current.confidence(),
            current.requestId(),
            current.traceparent(),
            current.corrections(),
            new Review(doubt, current.uncalibrated())),
        versions,
        deferral,
        transcript,
        dimensions);
  }

  /** @param rubricVersionId versión de rúbrica aplicada
   * @param rubricKind tipo de rúbrica
   * @param provider proveedor del modelo
   * @param modelVersionId versión del modelo
   * @param promptVersion identificador (no el texto) del prompt
   * @param policyVersion versión de la política */
  public record Versions(
      UUID rubricVersionId,
      String rubricKind,
      String provider,
      String modelVersionId,
      String promptVersion,
      String policyVersion) { }

  /** @param retryCount reintentos realizados
   * @param lastReason último motivo de diferimiento
   * @param incidentId incidente asociado al diferimiento */
  public record Deferral(Integer retryCount, String lastReason, UUID incidentId) { }

  /** @param items elementos de la página, tal como se guardaron
   * @param total elementos de la transcripción completa
   * @param page número de página, desde 0
   * @param size tamaño de página pedido */
  public record Transcript(List<JsonNode> items, int total, int page, int size) {

    /** Copia los elementos para que la página sea inmutable. */
    public Transcript {
      items = List.copyOf(items);
    }
  }
}
