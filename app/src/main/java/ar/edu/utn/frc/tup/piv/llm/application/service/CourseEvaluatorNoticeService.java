package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.OfferedEvaluatorExpiredException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.Notice;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Aviso único al curso cuando el admin cambió el evaluador global: se queda
 * con el que tenía (KEEP) o pasa al nuevo, pendiente de calibración (SWITCH). */
@Service
public class CourseEvaluatorNoticeService {
  /** Función del evaluador en {@code course_function_model_config}. */
  private static final String EVALUATOR = "evaluator";
  /** El curso se queda con el que tenía. */
  public static final String KEEP = "KEEP";
  /** El curso pasa al nuevo, pendiente de su calibración. */
  public static final String SWITCH = "SWITCH";

  /** Avisos y modelo fijado. */
  private final CourseEvaluatorNoticePort notices;
  /** Evaluador propio del curso. */
  private final CourseModelAssignmentPort assignments;
  /** Candidatos de calibración vigentes. */
  private final CalibrationDraftRunPort runs;

  /** @param noticesParam avisos de cambio de evaluador
   * @param assignmentsParam modelos por curso
   * @param runsParam candidatos de calibración */
  public CourseEvaluatorNoticeService(CourseEvaluatorNoticePort noticesParam,
      CourseModelAssignmentPort assignmentsParam, CalibrationDraftRunPort runsParam) {
    this.notices = noticesParam;
    this.assignments = assignmentsParam;
    this.runs = runsParam;
  }

  /** @param courseId curso
   * @return su aviso sin responder, si tiene */
  @Transactional(readOnly = true)
  public Optional<Notice> pending(UUID courseId) {
    return notices.pending(courseId);
  }

  /** @param courseId curso
   * @param decision KEEP o SWITCH
   * @param actor docente que responde
   * @return el aviso respondido
   * @throws CodedException 422 con otra decisión, 409 si el nuevo ya no es candidato */
  // Solo el 409 por modelo vencido conserva el cierre EXPIRED (el aviso con un modelo que
  // ya no sirve no vuelve a aparecer); cualquier otra falla, p. ej. al fijar el modelo,
  // revierte también el cierre del aviso.
  @Transactional(noRollbackFor = OfferedEvaluatorExpiredException.class)
  public Notice decide(UUID courseId, String decision, CallerIdentity actor) {
    if (!KEEP.equals(decision) && !SWITCH.equals(decision)) {
      throw CatalogCodes.unprocessable("La decisión es KEEP o SWITCH", "decision",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
    Notice notice = notices.pending(courseId)
        .orElseThrow(() -> new ResourceNotFoundException("El curso no tiene un aviso sin responder"));
    if (SWITCH.equals(decision)) {
      requireOfferedStillCalibratable(notice, actor);
    }
    // Primero se cierra el aviso: con KEEP y SWITCH a la vez gana uno solo y el
    // curso nunca pasa al nuevo con el aviso cerrado como KEEP.
    requireClaimed(notices.resolve(notice, decision, actor.delegatedUserId()));
    if (SWITCH.equals(decision)) {
      switchTo(notice, actor);
    }
    return notice;
  }

  // Igual que "Personalizar para este curso": el nuevo queda pendiente y el
  // curso sigue corrigiendo con el que tenía hasta que se active su calibración.
  private void requireOfferedStillCalibratable(Notice notice, CallerIdentity actor) {
    UUID offered = notice.offered().id();
    if (runs.candidates().stream().noneMatch(candidate -> offered.equals(candidate.id()))) {
      requireClaimed(notices.resolve(notice, "EXPIRED", actor.delegatedUserId()));
      throw new OfferedEvaluatorExpiredException(
          "El modelo que eligió el administrador ya no se puede calibrar", Map.of("deploymentId", offered));
    }
  }

  // El cierre compara la oferta leída: si el admin la refrescó o alguien ya
  // respondió, la decisión se tomó sobre algo viejo y no se aplica.
  private static void requireClaimed(boolean claimed) {
    if (!claimed) {
      throw new CodedException(CatalogCodes.CONFLICT, "El aviso cambió o ya fue respondido", Map.of());
    }
  }

  private void switchTo(Notice notice, CallerIdentity actor) {
    UUID offered = notice.offered().id();
    assignments.replace(notice.courseId(), EVALUATOR,
        new CourseModelAssignmentPort.Assignment(offered, List.of(), "PENDING_CALIBRATION"),
        actor.delegatedUserId());
  }
}
