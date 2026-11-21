package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Quién puede abrir el cuaderno y dónde: el alumno activo del curso, por sí
 * mismo, y solo donde el agente responde y el cuaderno está encendido. Lo
 * comparten todos los controllers del cuaderno. */
@Component
public class NotebookAccess {
  /** Alumno activo del curso. */
  private final ActiveStudentAuthorization students;
  /** Habilitación del agente en el curso. */
  private final AgentEnablementService enablement;
  /** Modo de IA del curso. */
  private final CourseAiGuard guard;
  /** Activación del cuaderno. */
  private final NotebookSettings settings;
  /** Cuaderno disponible en la institución y el curso. */
  private final NotebookCourseSettingsService courses;

  /** @param studentsParam alumno activo del curso
   * @param enablementParam habilitación del agente en el curso
   * @param guardParam modo de IA del curso
   * @param settingsParam activación del cuaderno
   * @param coursesParam cuaderno disponible en la institución y el curso */
  @Autowired
  public NotebookAccess(ActiveStudentAuthorization studentsParam, AgentEnablementService enablementParam,
      CourseAiGuard guardParam, NotebookSettings settingsParam, NotebookCourseSettingsService coursesParam) {
    this.students = studentsParam;
    this.enablement = enablementParam;
    this.guard = guardParam;
    this.settings = settingsParam;
    this.courses = coursesParam;
  }

  /** Sin lo que fija cada curso: rige solo la activación global.
   * @param studentsParam alumno activo del curso
   * @param enablementParam habilitación del agente en el curso
   * @param guardParam modo de IA del curso
   * @param settingsParam activación del cuaderno */
  public NotebookAccess(ActiveStudentAuthorization studentsParam, AgentEnablementService enablementParam,
      CourseAiGuard guardParam, NotebookSettings settingsParam) {
    this(studentsParam, enablementParam, guardParam, settingsParam, null);
  }

  /** @param courseId curso
   * @return el alumno autenticado, si es una persona y un alumno activo del curso */
  public CallerIdentity requireHumanStudent(UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    return students.require(courseId, HumanPrincipalSupport.requireUser());
  }

  /** @param courseId curso
   * @return si el cuaderno responde en el curso */
  public boolean available(UUID courseId) {
    return settings.enabled() && enablement.isEnabled(courseId) && guard.allows(courseId)
        && (courses == null || courses.notebookOn(courseId));
  }

  /** Corta con un 409 si el cuaderno no está disponible en el curso.
   * @param courseId curso */
  public void requireAvailable(UUID courseId) {
    if (!available(courseId)) {
      throw LlmErrorCode.LLM_AGENT_CHAT_UNAVAILABLE.exception("El cuaderno no está disponible en este curso",
          Map.of("courseId", courseId.toString()));
    }
  }
}
