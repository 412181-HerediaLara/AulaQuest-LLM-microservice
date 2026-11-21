package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import java.util.UUID;
import org.springframework.stereotype.Service;

/** Cuántos créditos cuesta una pregunta del cuaderno en un curso: con la key
 * de la institución, su precio; con la key del docente, el que él fija (sin
 * fijar, no cobra). El cobro lo llama al descontar la respuesta. */
@Service
public class NotebookQuestionPricing {
  /** Lo que rige en cada curso. */
  private final NotebookCourseSettingsService settings;

  /** @param settingsParam lo que rige en cada curso */
  public NotebookQuestionPricing(NotebookCourseSettingsService settingsParam) {
    this.settings = settingsParam;
  }

  /** @param courseCohortId curso
   * @return el precio por pregunta y quién lo fija */
  public QuestionPrice priceFor(UUID courseCohortId) {
    var effective = settings.effective(courseCohortId);
    return new QuestionPrice(effective.rules().priceCredits(),
        effective.teacherKey() ? Source.COURSE : Source.INSTITUTION);
  }

  /** Quién fija el precio. */
  public enum Source {
    /** La institución: el curso responde con su key. */
    INSTITUTION,
    /** El docente: el curso responde con su key. */
    COURSE
  }

  /** @param credits créditos por pregunta, 0 si no cobra
   * @param source quién lo fija */
  public record QuestionPrice(long credits, Source source) { }
}
