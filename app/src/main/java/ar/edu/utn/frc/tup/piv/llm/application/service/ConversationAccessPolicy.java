package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationOwnershipException;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Valida los permisos de acceso y consulta sobre una conversación. */
@Component
public class ConversationAccessPolicy {

  /** Constructor por defecto. */
  ConversationAccessPolicy() {
    // Componente de políticas sin estado.
  }

  /** Valida si el usuario solicitante tiene permisos sobre la conversación.
   * @param conversation conversación destino
   * @param conversationId id de la conversación
   * @param requesterId usuario solicitante
   * @param teacherCourseIds cursos asignados al docente
   * @param isTeacher indicador de rol docente */
  public void assertCanAccess(
      Conversation conversation,
      UUID conversationId,
      UUID requesterId,
      Set<String> teacherCourseIds,
      boolean isTeacher) {
    if (requesterId != null && Objects.equals(requesterId, conversation.learnerId())) {
      return;
    }
    if (isTeacher
        && conversation.courseCohortId() != null
        && teacherCourseIds != null
        && teacherCourseIds.contains(conversation.courseCohortId().toString())) {
      return;
    }
    if (isAuthorizedTeacher(conversation)) {
      return;
    }
    throw new ConversationOwnershipException(conversationId);
  }

  private boolean isAuthorizedTeacher(Conversation conversation) {
    if (conversation == null || conversation.courseCohortId() == null) {
      return false;
    }
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth == null) {
      return false;
    }
    var details = GatewayIdentitySupport.detailsOf(auth);
    boolean hasTeacherRole =
        auth.getAuthorities().stream()
                .anyMatch(a -> GatewayIdentitySupport.isTeacherRole(a.getAuthority()))
            || (details.userRoles() != null
                && details.userRoles().stream()
                    .anyMatch(GatewayIdentitySupport::isTeacherRole));
    if (!hasTeacherRole) {
      return false;
    }
    String courseIdStr = conversation.courseCohortId().toString();
    return details.teacherCourseIds() != null && details.teacherCourseIds().contains(courseIdStr);
  }
}
