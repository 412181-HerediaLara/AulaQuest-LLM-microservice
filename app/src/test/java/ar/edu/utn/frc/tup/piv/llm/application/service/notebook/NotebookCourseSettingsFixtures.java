package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookResetTime;

/** Arma el servicio del cuaderno por curso con la institución de los tests. */
public final class NotebookCourseSettingsFixtures {
  /** Techo de subida de los tests: 25 MB. */
  public static final long UPLOAD_LIMIT = 25L * 1024 * 1024;

  private NotebookCourseSettingsFixtures() { }

  /** @param port lo fijado por curso
   * @param bounds defaults y máximos de la institución
   * @return el servicio con la key de la institución */
  public static NotebookCourseSettingsService service(NotebookCourseSettingsPort port, NotebookCourseBounds bounds) {
    return service(port, bounds, false);
  }

  /** @param port lo fijado por curso
   * @param bounds defaults y máximos de la institución
   * @param teacherKey si el curso responde con la key del docente: solo así rige lo fijado
   * @return el servicio */
  public static NotebookCourseSettingsService service(NotebookCourseSettingsPort port, NotebookCourseBounds bounds,
      boolean teacherKey) {
    return service(port, institution(bounds, false, 0), teacherKey);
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
   * @return la institución, con el cuaderno disponible y reinicio a las 00:00 */
  public static NotebookInstitutionPolicyPort institution(NotebookCourseBounds bounds, boolean studentKey,
      long price) {
    var policy = new NotebookInstitutionPolicy(new NotebookInstitutionPolicy.Switches(true, studentKey),
        bounds.defaults(), NotebookResetTime.MIDNIGHT, new NotebookInstitutionPolicy.Bounds(bounds.fileCeilings(),
            bounds.interactionCeilings(), bounds.interactionDefaults()), price);
    return course -> policy;
  }
}
