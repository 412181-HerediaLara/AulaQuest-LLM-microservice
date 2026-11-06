package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationOwnershipException;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Valida los permisos de acceso y consulta sobre una conversación. El
 * acceso docente lo confirma Cursos, nunca un header del cliente
 * ({@code X-Teacher-Course-Ids}, LLM-003): si Cursos falla, no se concede. */
@Component
public class ConversationAccessPolicy {

  /** Membresía por cohorte en Cursos; {@code null} niega todo acceso docente. */
  private final CourseMembershipPort memberships;

  /** Sin Cursos: solo el alumno dueño accede (fail-closed para docentes). */
  ConversationAccessPolicy() {
    this(null);
  }

  /** @param membershipsParam membresía por cohorte en Cursos */
  @Autowired
  public ConversationAccessPolicy(CourseMembershipPort membershipsParam) {
    this.memberships = membershipsParam;
  }

  /** Valida si el usuario solicitante tiene permisos sobre la conversación.
   * @param conversation conversación destino
   * @param conversationId id de la conversación
   * @param requesterId usuario solicitante
   * @param teacher docente que consulta, o {@code null} si no tiene rol
   *     docente */
  public void assertCanAccess(
      Conversation conversation,
      UUID conversationId,
      UUID requesterId,
      CallerIdentity teacher) {
    if (requesterId != null && Objects.equals(requesterId, conversation.learnerId())) {
      return;
    }
    if (teacher != null
        && conversation.courseCohortId() != null
        && teachesCohort(conversation.courseCohortId(), teacher)) {
      return;
    }
    throw new ConversationOwnershipException(conversationId);
  }

  /** Un 403 de Cursos (no pertenece) niega; un 503 se propaga sin conceder.
   * @param courseCohortId cohorte de la conversación
   * @param teacher docente que consulta
   * @return si Cursos confirma un rol docente activo en esa cohorte */
  private boolean teachesCohort(UUID courseCohortId, CallerIdentity teacher) {
    if (memberships == null || teacher.delegatedUserId() == null) {
      return false;
    }
    try {
      return memberships
          .membership(courseCohortId, teacher.delegatedUserId(), teacher)
          .isActiveCourseTeacher();
    } catch (CodedException rejected) {
      if (CatalogCodes.FORBIDDEN.equals(rejected.code())) {
        return false;
      }
      throw rejected;
    }
  }
}
