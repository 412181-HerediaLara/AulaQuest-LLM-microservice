package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.AppealPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.AppealStatus;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationAppeal;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationAppealPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PublishedEvaluationQueryPort;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** El alumno apela su nota y el docente lista las apelaciones (US #4424).
 * Una por evaluación, dentro del plazo desde su publicación. */
@Service
public class EvaluationAppealService {
  /** Mismo mensaje para un intento inexistente y uno ajeno. */
  public static final String NOT_FOUND = "No hay una evaluación publicada para ese intento";

  /** Largo máximo del motivo, el mismo que acepta la base. */
  static final int MAX_REASON = 2000;

  /** Tamaño de página máximo del listado. */
  static final int MAX_SIZE = 100;

  /** Evaluaciones publicadas, append-only. */
  private final PublishedEvaluationQueryPort published;

  /** Apelaciones registradas. */
  private final EvaluationAppealPort appeals;

  /** Reloj para medir el plazo. */
  private final Clock clock;

  /** Días desde la publicación en que se puede apelar. */
  private final Duration window;

  /** @param publishedParam evaluaciones publicadas
   * @param appealsParam apelaciones registradas
   * @param clockParam reloj para medir el plazo
   * @param windowDays días de plazo desde la publicación */
  public EvaluationAppealService(
      PublishedEvaluationQueryPort publishedParam,
      EvaluationAppealPort appealsParam,
      Clock clockParam,
      @Value("${llm.evaluation.appeal-window-days:14}") int windowDays) {
    this.published = publishedParam;
    this.appeals = appealsParam;
    this.clock = clockParam;
    this.window = Duration.ofDays(windowDays);
  }

  /** @param attemptId intento apelado
   * @param learnerId alumno que apela
   * @param reason motivo, obligatorio
   * @return la apelación registrada
   * @throws CodedException 400 sin motivo, 404 si no existe o es
   *     ajeno, 409 si ya fue apelada, 422 si venció el plazo */
  @Transactional
  public EvaluationAppeal submit(UUID attemptId, UUID learnerId, String reason) {
    String cleaned = requireReason(reason);
    var evaluation =
        published
            .findPublishedByAttempt(attemptId)
            .filter(row -> row.learnerId().equals(learnerId))
            .orElseThrow(
                () ->
                    new CodedException(
                        CatalogCodes.LLM_EVALUATION_NOT_FOUND,
                        NOT_FOUND,
                        Map.of("attemptId", attemptId.toString())));
    if (clock.instant().isAfter(evaluation.publishedAt().plus(window))) {
      throw new CodedException(
          CatalogCodes.LLM_APPEAL_WINDOW_EXPIRED,
          "Venció el plazo de " + window.toDays() + " días para apelar esta nota",
          Map.of("windowDays", window.toDays()));
    }
    var appeal =
        new EvaluationAppeal(
            UUID.randomUUID(),
            evaluation.id(),
            new EvaluationAppeal.Owner(attemptId, evaluation.courseCohortId(), learnerId),
            cleaned,
            clock.instant());
    return appeals
        .insert(appeal)
        .orElseThrow(
            () ->
                new CodedException(
                    CatalogCodes.LLM_APPEAL_ALREADY_EXISTS,
                    "Esa nota ya fue apelada",
                    Map.of("attemptId", attemptId.toString())));
  }

  /** @param courseId cohorte del curso
   * @param status OPEN, RESOLVED o REJECTED; {@code null} para todos
   * @param page número de página, desde 0
   * @param size tamaño de página, de 1 a 100
   * @return la página de apelaciones; 400 si el pedido es inválido */
  @Transactional(readOnly = true)
  public AppealPage list(UUID courseId, String status, int page, int size) {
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
    return appeals.list(courseId, parseStatus(status), page, size);
  }

  private static String requireReason(String reason) {
    String cleaned = reason == null ? "" : reason.trim();
    if (cleaned.isEmpty()) {
      throw CatalogCodes.invalid(
          "El motivo de la apelación es obligatorio",
          "reason",
          CatalogCodes.VALIDATION_REQUIRED,
          Map.of());
    }
    if (cleaned.length() > MAX_REASON) {
      throw CatalogCodes.invalid(
          "El motivo no puede superar los " + MAX_REASON + " caracteres",
          "reason",
          CatalogCodes.VALIDATION_TOO_LONG,
          Map.of("max", MAX_REASON));
    }
    return cleaned;
  }

  private static AppealStatus parseStatus(String status) {
    if (status == null) {
      return null;
    }
    return Arrays.stream(AppealStatus.values())
        .filter(candidate -> candidate.name().equals(status))
        .findFirst()
        .orElseThrow(
            () ->
                CatalogCodes.invalid(
                    "status debe ser uno de " + Arrays.toString(AppealStatus.values()),
                    "status",
                    CatalogCodes.VALIDATION_INVALID_VALUE,
                    Map.of("allowed", Arrays.stream(AppealStatus.values()).map(Enum::name).toList())));
  }
}
