package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Cuántos créditos cuesta una pregunta del cuaderno en un curso. Hoy rige el
 * precio de la organización; el precio propio del curso que responde con la
 * key del docente se suma aparte. */
@Service
public class NotebookQuestionPricing {
  /** Lo que fija el ADMIN para la organización del curso. */
  private final NotebookInstitutionPolicyPort institution;

  /** @param institutionParam lo que fija el ADMIN para la organización del curso */
  public NotebookQuestionPricing(NotebookInstitutionPolicyPort institutionParam) {
    this.institution = institutionParam;
  }

  /** @param courseCohortId curso
   * @return precio por pregunta y quién lo fija */
  public QuestionPrice priceFor(UUID courseCohortId) {
    return new QuestionPrice(institution.forCourse(courseCohortId).questionPriceCredits(), Source.INSTITUTION);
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
