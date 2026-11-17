package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookTurnService;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Controles del chat del cuaderno: cancelar una pregunta que todavía se está
 * respondiendo y limpiar una conversación. Solo el alumno activo del curso,
 * por sí mismo y sobre lo suyo. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook")
public class NotebookChatController {
  /** Permiso para cancelar y limpiar. */
  private static final String WRITE = "llm.conversation.write";

  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** Cancelar una pregunta. */
  private final NotebookTurnService turns;
  /** Limpiar una conversación. */
  private final NotebookChatService chat;

  /** @param accessParam quién puede abrir el cuaderno y dónde
   * @param turnsParam cancelar una pregunta
   * @param chatParam limpiar una conversación */
  public NotebookChatController(NotebookAccess accessParam, NotebookTurnService turnsParam,
      NotebookChatService chatParam) {
    this.access = accessParam;
    this.turns = turnsParam;
    this.chat = chatParam;
  }

  /** @param courseId cohorte
   * @param idempotencyKey clave con la que se mandó la pregunta
   * @return 204 si se canceló o ya estaba cancelada; 409 si ya terminó */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PostMapping("/questions/{idempotencyKey}/cancel")
  public ResponseEntity<Void> cancel(@PathVariable UUID courseId, @PathVariable UUID idempotencyKey) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    turns.cancel(courseId, student, idempotencyKey);
    return ResponseEntity.noContent().build();
  }

  /** @param courseId cohorte
   * @param conversationId conversación; sin ella, la de por defecto
   * @return 204 con los mensajes de la conversación borrados */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @DeleteMapping("/messages")
  public ResponseEntity<Void> clear(@PathVariable UUID courseId,
      @RequestParam(value = "conversation_id", required = false) UUID conversationId) {
    var student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    chat.clear(courseId, student, conversationId);
    return ResponseEntity.noContent().build();
  }
}
