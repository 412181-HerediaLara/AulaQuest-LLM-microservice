package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import java.util.UUID;
import org.springframework.stereotype.Service;

/** Cuántos créditos cuesta una pregunta del cuaderno en un curso: con la key
 * de la institución, el precio del ADMIN; con la key del docente, el que él
 * fija (sin fijar, el del ADMIN). El cobro lo llama al descontar la respuesta. */
@Service
public class NotebookQuestionPricing {
  /** Lo que rige en cada curso. */
  private final NotebookCourseSettingsService settings;

  /** @param settingsParam lo que rige en cada curso */
  public NotebookQuestionPricing(NotebookCourseSettingsService settingsParam) {
    this.settings = settingsParam;
  }

  /** @param courseCohortId curso
   * @return precio por pregunta y quién lo fija */
  public QuestionPrice priceFor(UUID courseCohortId) {
    var effective = settings.effective(courseCohortId);
    return new QuestionPrice(effective.rules().priceCredits(),
        effective.teacherKey() ? Source.COURSE : Source.INSTITUTION);
  }

  /** Quién fija el precio. */
  public enum Source {
    /** El ADMIN, para toda la organización. */
    INSTITUTION,
    /** El docente, en un curso que responde con su key. */
    COURSE
  }

  /** @param credits créditos por pregunta; 0 es gratis
   * @param source quién lo fija */
  public record QuestionPrice(long credits, Source source) {
    /** @return si la pregunta no cuesta créditos */
    public boolean free() {
      return credits == 0;
    }
  }
}
