package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationDetail;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationState;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherEvaluationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherEvaluationQueryPort.Criteria;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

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

  /** @param queriesParam puerto de consulta de evaluaciones del curso */
  public TeacherEvaluationQueryService(TeacherEvaluationQueryPort queriesParam) {
    this.queries = queriesParam;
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
        new Criteria(parseState(filter.state()), filter.minScore(), filter.maxScore());
    return queries.list(courseId, criteria, page, size);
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
    return queries
        .detail(courseId, attemptId, page, size)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND));
  }

  /** @param state estado pedido, o {@code null}
   * @param minScore puntaje mínimo, o {@code null}
   * @param maxScore puntaje máximo, o {@code null} */
  public record Filter(String state, Integer minScore, Integer maxScore) { }

  private static void requirePage(int page, int size) {
    if (page < 0) {
      throw badRequest("page debe ser mayor o igual a 0");
    }
    if (size < 1 || size > MAX_SIZE) {
      throw badRequest("size debe estar entre 1 y " + MAX_SIZE);
    }
  }

  private static void requireScore(Integer score, String name) {
    if (score != null && (score < 0 || score > MAX_SCORE)) {
      throw badRequest(name + " debe estar entre 0 y " + MAX_SCORE);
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

  private static ResponseStatusException badRequest(String reason) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
  }
}
