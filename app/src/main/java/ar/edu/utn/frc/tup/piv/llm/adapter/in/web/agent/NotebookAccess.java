package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import java.util.Map;
import java.util.UUID;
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

  /** @param studentsParam alumno activo del curso
   * @param enablementParam habilitación del agente en el curso
   * @param guardParam modo de IA del curso
   * @param settingsParam activación del cuaderno */
  public NotebookAccess(ActiveStudentAuthorization studentsParam, AgentEnablementService enablementParam,
      CourseAiGuard guardParam, NotebookSettings settingsParam) {
    this.students = studentsParam;
    this.enablement = enablementParam;
    this.guard = guardParam;
    this.settings = settingsParam;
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
    return settings.enabled() && enablement.isEnabled(courseId) && guard.allows(courseId);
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
