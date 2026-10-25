package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import java.util.Map;
import java.util.UUID;

/** Consulta RAG propia o docente; nunca autoriza mutaciones. */
final class RagParticipantAuthorization {
  private RagParticipantAuthorization() {
    // Política sin estado; no se instancia.
  }

  static boolean require(UUID course, UUID learner, CallerIdentity actor, CourseMembershipPort memberships, boolean admin) {
    if (course != null && admin) {
      return false;
    }
    if (course != null && actor != null && actor.delegatedUserId() != null) {
      var membership = memberships.membership(course, actor.delegatedUserId(), actor);
      if (membership.isActiveCourseTeacher()) {
        return false;
      }
      if (membership.isActiveStudent() && actor.delegatedUserId().equals(learner)) {
        return true;
      }
    }
    throw LlmErrorCode.LLM_COURSE_NOT_TEACHER.exception("El actor no puede administrar este curso",
        course == null ? Map.of() : Map.of("courseId", course.toString()));
  }
}
