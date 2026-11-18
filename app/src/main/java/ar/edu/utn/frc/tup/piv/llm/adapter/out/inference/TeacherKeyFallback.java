package ar.edu.utn.frc.tup.piv.llm.adapter.out.inference;

import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceProviderRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceRequestTooLargeException;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;

/** Tells why the organization key graded instead of the teacher key. */
final class TeacherKeyFallback {

  private TeacherKeyFallback() { }

  // The teacher key was tried and failed (rejected by the provider, or could
  // not be served), or it was not tried because it is suspended, outside the
  // admitted models, or missing.
  static ModelRun.FallbackReason reason(PersonalKeyRouting routing,
      FunctionAvailabilityResolver.Decision decision, RuntimeException teacherFailure,
      AiCallAttribution attribution) {
    if (decision.primary() == FunctionAvailabilityResolver.Source.PERSONAL) {
      return teacherFailure instanceof InferenceProviderRejectedException
          || teacherFailure instanceof InferenceRequestTooLargeException
          ? ModelRun.FallbackReason.TEACHER_KEY_REJECTED : ModelRun.FallbackReason.TEACHER_KEY_UNAVAILABLE;
    }
    var check = routing == null ? null : routing.inspect(PersonalKeyUse.PRACTICAL_GRADER, attribution);
    if (check == null) {
      return ModelRun.FallbackReason.NO_TEACHER_KEY;
    }
    return switch (check.state()) {
      case SUSPENDED, NO_BALANCE -> ModelRun.FallbackReason.TEACHER_KEY_SUSPENDED;
      case NOT_ALLOWED -> ModelRun.FallbackReason.TEACHER_KEY_NOT_ALLOWED;
      case USABLE, STUDENT_CAP -> ModelRun.FallbackReason.TEACHER_KEY_UNAVAILABLE;
      case ABSENT -> ModelRun.FallbackReason.NO_TEACHER_KEY;
    };
  }
}
