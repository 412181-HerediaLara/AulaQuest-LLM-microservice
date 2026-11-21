package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookStudentKeySwitch;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** El interruptor de la key del alumno en el cuaderno: con la key de la
 * institución, el del ADMIN; con la del docente, el suyo, nunca más que el
 * del ADMIN. */
@Component
public class DefaultNotebookStudentKeySwitch implements NotebookStudentKeySwitch {
  /** Lo que rige en cada curso. */
  private final NotebookCourseSettingsService settings;

  /** @param settingsParam lo que rige en cada curso */
  public DefaultNotebookStudentKeySwitch(NotebookCourseSettingsService settingsParam) {
    this.settings = settingsParam;
  }

  /** {@inheritDoc} */
  @Override
  public boolean allows(UUID courseCohortId) {
    return settings.studentKeyOn(courseCohortId);
  }
}
