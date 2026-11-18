package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSummaryService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Resúmenes del cuaderno (SDD 19, F10): el alumno guarda como fuente propia,
 * con el alfiler, un resumen que le dio el agente. Solo el alumno activo del
 * curso, por sí mismo, y solo sus propios resúmenes. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook/messages")
public class NotebookSummaryController {
  /** Permiso para guardar el resumen como fuente. */
  private static final String WRITE = "llm.conversation.write";
  /** Largo máximo del título de la nota. */
  private static final int MAX_TITLE_CHARS = 255;

  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** Resúmenes guardados como nota. */
  private final NotebookSummaryService summaries;

  /** @param accessParam quién puede abrir el cuaderno y dónde
   * @param summariesParam resúmenes guardados como nota */
  public NotebookSummaryController(NotebookAccess accessParam, NotebookSummaryService summariesParam) {
    this.access = accessParam;
    this.summaries = summariesParam;
  }

  /** @param courseId cohorte
   * @param messageId resumen del agente
   * @param request título opcional de la nota
   * @return 202 con la nota: en cola si es nueva, o la que ya estaba */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PostMapping("/{messageId}/save-as-note")
  public ResponseEntity<NotebookController.SourceView> saveAsNote(@PathVariable UUID courseId,
      @PathVariable UUID messageId, @Valid @RequestBody(required = false) SaveRequest request) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var source = summaries.saveAsNote(courseId, student, messageId, request == null ? null : request.title());
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(NotebookController.SourceView.ofOwn(source));
  }

  /** @param title título de la nota; sin él, el del resumen */
  public record SaveRequest(@Size(max = MAX_TITLE_CHARS) String title) { }
}
