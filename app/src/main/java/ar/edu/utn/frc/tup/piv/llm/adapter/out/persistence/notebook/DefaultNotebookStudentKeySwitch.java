package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookStudentKeySwitch;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCourseExtras;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** El interruptor de la key del alumno en el cuaderno: lo permite la
 * institución y el docente no lo apagó en su curso. */
@Component
public class DefaultNotebookStudentKeySwitch implements NotebookStudentKeySwitch {
  /** Lo que fija la institución. */
  private final NotebookInstitutionPolicyPort institutions;
  /** Lo que fija el docente por curso. */
  private final NotebookCourseSettingsPort courses;

  /** @param institutionsParam lo que fija la institución
   * @param coursesParam lo que fija el docente por curso */
  public DefaultNotebookStudentKeySwitch(NotebookInstitutionPolicyPort institutionsParam,
      NotebookCourseSettingsPort coursesParam) {
    this.institutions = institutionsParam;
    this.courses = coursesParam;
  }

  /** {@inheritDoc} */
  @Override
  public boolean allows(UUID courseCohortId) {
    // Sin el permiso de la institución no hace falta leer el curso.
    return institutions.current().studentKeyAllowed() && courses.find(courseCohortId)
        .map(stored -> stored.overrides().extras()).orElse(NotebookCourseExtras.NONE).studentKeyOn(true);
  }
}
