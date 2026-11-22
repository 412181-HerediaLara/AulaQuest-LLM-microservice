package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDoubtView;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationDetail;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationState;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationSummary;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationDoubtPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherEvaluationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherEvaluationQueryPort.Criteria;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubtState;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lectura docente de evaluaciones de un curso (US #4998). */
@Service
public class TeacherEvaluationQueryService {
  /** Mismo mensaje para un intento inexistente y uno de otro curso. */
  public static final String NOT_FOUND = "No hay una evaluación para ese intento en el curso";

  /** Tamaño de página máximo. */
  static final int MAX_SIZE = 100;

  /** Puntaje máximo posible. */
  private static final int MAX_SCORE = 100;

  /** Consulta de evaluaciones publicadas y diferidas. */
  private final TeacherEvaluationQueryPort queries;

  /** Dudas de la IA sobre las notas, que se suman a cada fila. */
  private final EvaluationDoubtPort doubts;

  /** @param queriesParam puerto de consulta de evaluaciones del curso
   * @param doubtsParam dudas de la IA sobre las notas */
  public TeacherEvaluationQueryService(
      TeacherEvaluationQueryPort queriesParam, EvaluationDoubtPort doubtsParam) {
    this.queries = queriesParam;
    this.doubts = doubtsParam;
  }

  /** Lista los intentos del curso; 400 si el pedido es inválido.
   * @param courseId cohorte del curso
   * @param filter filtros del listado
   * @param page número de página, desde 0
   * @param size tamaño de página, de 1 a 100
   * @return la página de evaluaciones */
  @Transactional(readOnly = true)
  public TeacherEvaluationPage list(UUID courseId, Filter filter, int page, int size) {
    requirePage(page, size);
    requireScore(filter.minScore(), "min_score");
    requireScore(filter.maxScore(), "max_score");
    if (filter.minScore() != null
        && filter.maxScore() != null
        && filter.minScore() > filter.maxScore()) {
      throw badRequest("min_score no puede ser mayor que max_score");
    }
    var criteria =
        new Criteria(
            parseState(filter.state()),
            filter.minScore(),
            filter.maxScore(),
            parseDoubt(filter.doubt()));
    var found = queries.list(courseId, criteria, page, size);
    Map<UUID, AiDoubtView> views =
        doubts.viewsByAttempts(found.items().stream().map(TeacherEvaluationSummary::attemptId).toList());
    if (views.isEmpty()) {
      return found;
    }
    return new TeacherEvaluationPage(
        found.items().stream().map(item -> item.withAiDoubt(views.get(item.attemptId()))).toList(),
        found.total(),
        found.page(),
        found.size());
  }

  /** Detalle de un intento; 400 si la página es inválida, 404 si no existe.
   * @param courseId cohorte del curso
   * @param attemptId intento consultado
   * @param page página de la transcripción, desde 0
   * @param size tamaño de página de la transcripción, de 1 a 100
   * @return el detalle del intento */
  @Transactional(readOnly = true)
  public TeacherEvaluationDetail detail(UUID courseId, UUID attemptId, int page, int size) {
    requirePage(page, size);
    var found =
        queries
        .detail(courseId, attemptId, page, size)
        .orElseThrow(
            () ->
                new CodedException(
                    CatalogCodes.LLM_EVALUATION_NOT_FOUND,
                    NOT_FOUND,
                    Map.of("attemptId", attemptId.toString())));
    var view = doubts.viewsByAttempts(List.of(attemptId)).get(attemptId);
    return view == null ? found : found.withAiDoubt(view);
  }

  /** @param state estado pedido, o {@code null}
   * @param minScore puntaje mínimo, o {@code null}
   * @param maxScore puntaje máximo, o {@code null}
   * @param doubt estado de la duda de la IA pedido, o {@code null} */
  public record Filter(String state, Integer minScore, Integer maxScore, String doubt) {
    /** Filtro sin duda.
     * @param stateParam estado pedido, o {@code null}
     * @param minScoreParam puntaje mínimo, o {@code null}
     * @param maxScoreParam puntaje máximo, o {@code null} */
    public Filter(String stateParam, Integer minScoreParam, Integer maxScoreParam) {
      this(stateParam, minScoreParam, maxScoreParam, null);
    }
  }

  private static void requirePage(int page, int size) {
    if (page < 0) {
      throw CatalogCodes.invalid(
          "page debe ser mayor o igual a 0",
          "page",
          CatalogCodes.VALIDATION_OUT_OF_RANGE,
          Map.of("min", 0));
    }
    if (size < 1 || size > MAX_SIZE) {
      throw CatalogCodes.invalid(
          "size debe estar entre 1 y " + MAX_SIZE,
          "size",
          CatalogCodes.VALIDATION_OUT_OF_RANGE,
          Map.of("min", 1, "max", MAX_SIZE));
    }
  }

  private static void requireScore(Integer score, String name) {
    if (score != null && (score < 0 || score > MAX_SCORE)) {
      throw CatalogCodes.invalid(
          name + " debe estar entre 0 y " + MAX_SCORE,
          name,
          CatalogCodes.VALIDATION_OUT_OF_RANGE,
          Map.of("min", 0, "max", MAX_SCORE));
    }
  }

  private static TeacherEvaluationState parseState(String state) {
    if (state == null) {
      return null;
    }
    return Arrays.stream(TeacherEvaluationState.values())
        .filter(candidate -> candidate.name().equals(state))
        .findFirst()
        .orElseThrow(
            () ->
                badRequest(
                    "state debe ser uno de " + Arrays.toString(TeacherEvaluationState.values())));
  }

  private static EvaluationDoubtState parseDoubt(String doubt) {
    if (doubt == null) {
      return null;
    }
    return Arrays.stream(EvaluationDoubtState.values())
        .filter(candidate -> candidate.name().equals(doubt))
        .findFirst()
        .orElseThrow(
            () ->
                CatalogCodes.invalid(
                    "doubt debe ser uno de " + Arrays.toString(EvaluationDoubtState.values()),
                    "doubt",
                    CatalogCodes.VALIDATION_INVALID_VALUE,
                    Map.of(
                        "allowed",
                        Arrays.stream(EvaluationDoubtState.values()).map(Enum::name).toList())));
  }

  private static CodedException badRequest(String reason) {
    return CatalogCodes.invalid(reason);
  }
}
