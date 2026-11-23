package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookKeyPreferenceService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookStatusService;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookKeySource;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** El alumno elige con qué key le responde el cuaderno del curso: la del curso
 * o la propia. Solo el alumno activo del curso, por sí mismo. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook/key")
public class NotebookKeyController {
  /** Permiso de escritura del chat del agente. */
  private static final String CONVERSATION_WRITE = "llm.conversation.write";

  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** Elección de la key. */
  private final NotebookKeyPreferenceService preferences;
  /** Tope diario con la key propia. */
  private final NotebookStatusService status;

  /** @param accessParam quién puede abrir el cuaderno y dónde
   * @param preferencesParam elección de la key
   * @param statusParam tope diario con la key propia */
  public NotebookKeyController(NotebookAccess accessParam, NotebookKeyPreferenceService preferencesParam,
      NotebookStatusService statusParam) {
    this.access = accessParam;
    this.preferences = preferencesParam;
    this.status = statusParam;
  }

  /** @param courseId cohorte
   * @param request {@code {"source": "course" | "student"}}
   * @return con qué key responde desde ahora y por qué */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PutMapping
  public NotebookStatusView.Key choose(@PathVariable UUID courseId, @RequestBody KeyRequest request) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var source = NotebookKeySource.parse(request == null ? null : request.source())
        .orElseThrow(() -> CatalogCodes.unprocessable("El valor de source tiene que ser course o student", "source",
            CatalogCodes.VALIDATION_INVALID_VALUE, Map.of()));
    var chosen = preferences.choose(courseId, student, source);
    return NotebookStatusView.Key.of(chosen, status.studentDailyLimit(courseId, student));
  }

  /** @param source {@code course} o {@code student} */
  public record KeyRequest(String source) { }
}
