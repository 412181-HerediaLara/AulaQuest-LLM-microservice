package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort.Institution;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort.Limits;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.ResetSchedule;

/** Arma el servicio de lo que fija el docente con la institución de los tests. */
public final class NotebookCourseSettingsFixtures {
  /** Techo de subida de los tests: 25 MB. */
  public static final long UPLOAD_LIMIT = 25L * 1024 * 1024;

  private NotebookCourseSettingsFixtures() { }

  /** @param port lo fijado por curso
   * @param bounds defaults y máximos de la institución
   * @return el servicio con la key de la institución */
  public static NotebookCourseSettingsService service(NotebookCourseSettingsPort port, NotebookCourseBounds bounds) {
    return service(port, institution(bounds, false, 0), false);
  }

  /** @param port lo fijado por curso
   * @param institution lo que fija la institución
   * @param teacherKey si el curso responde con la key del docente
   * @return el servicio */
  public static NotebookCourseSettingsService service(NotebookCourseSettingsPort port,
      NotebookInstitutionPolicyPort institution, boolean teacherKey) {
    AgentChatPolicy keys = mock(AgentChatPolicy.class);
    when(keys.personalFirst(any())).thenReturn(teacherKey);
    return new NotebookCourseSettingsService(port, institution, keys, UPLOAD_LIMIT);
  }

  /** @param bounds defaults y máximos
   * @param studentKey si permite la key del alumno
   * @param price precio por pregunta
   * @return la institución, con el cuaderno disponible y reinicio estándar */
  public static NotebookInstitutionPolicyPort institution(NotebookCourseBounds bounds, boolean studentKey,
      long price) {
    var defaults = bounds.defaults();
    var institution = new Institution(true, studentKey, new Limits(defaults.files(), bounds.fileCeilings(),
        bounds.interactionDefaults(), bounds.interactionCeilings()),
        ResetSchedule.standard(defaults.interactions().period()), price);
    return () -> institution;
  }
}
