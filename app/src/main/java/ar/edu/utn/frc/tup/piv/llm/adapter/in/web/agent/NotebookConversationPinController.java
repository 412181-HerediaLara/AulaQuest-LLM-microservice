package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookConversationService;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** El alumno fija conversaciones del cuaderno para tenerlas arriba del
 * historial, y las quita de fijados. Sin tope; solo el dueño. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook/conversations/{conversationId}/pin")
public class NotebookConversationPinController {
  /** Permiso para cambiar conversaciones. */
  private static final String WRITE = "llm.conversation.write";

  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** Conversaciones del cuaderno. */
  private final NotebookConversationService conversations;

  /** @param accessParam quién puede abrir el cuaderno y dónde
   * @param conversationsParam conversaciones del cuaderno */
  public NotebookConversationPinController(NotebookAccess accessParam,
      NotebookConversationService conversationsParam) {
    this.access = accessParam;
    this.conversations = conversationsParam;
  }

  /** @param courseId cohorte
   * @param conversationId conversación; fijarla de nuevo no cambia cuándo se fijó
   * @return la conversación fijada */
  @RequirePermission(value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PutMapping
  public NotebookController.ConversationView pin(@PathVariable UUID courseId, @PathVariable UUID conversationId) {
    return change(courseId, conversationId, true);
  }

  /** @param courseId cohorte
   * @param conversationId conversación
   * @return la conversación, ya sin fijar */
  @RequirePermission(value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @DeleteMapping
  public NotebookController.ConversationView unpin(@PathVariable UUID courseId, @PathVariable UUID conversationId) {
    return change(courseId, conversationId, false);
  }

  private NotebookController.ConversationView change(UUID courseId, UUID conversationId, boolean pinned) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    return NotebookController.ConversationView.of(conversations.pin(courseId, student, conversationId, pinned));
  }
}
