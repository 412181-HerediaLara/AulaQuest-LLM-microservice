package ar.edu.utn.frc.tup.piv.llm.application.functiongate;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;

/** Side-effect-free admission decision for an AI function. */
public interface FunctionGate {

  /** Origin of the credential that would pay for the call. */
  enum Source {
    /** Platform-owned credential. */
    SYSTEM,
    /** Credential owned by a teacher. */
    TEACHER,
    /** Credential owned by a student. */
    STUDENT
  }

  /** Outcome of evaluating the gate. */
  enum Reason {
    /** The call may proceed. */
    ALLOWED,
    /** The organization switched the function off. */
    FUNCTION_DISABLED,
    /** The function only accepts teacher-owned keys. */
    FUNCTION_TEACHER_KEY_ONLY,
    /** The tutor profile needs a moderator that is not available. */
    MODERATOR_UNAVAILABLE,
    /** No model is assigned to the function. */
    NO_MODEL_ASSIGNED
  }

  // Admission request.
  // - function: function being invoked
  // - organizationId: organization that owns the call, if known
  // - courseCohortId: course cohort of the call, if any
  // - domain: domain of the call
  // - source: origin of the credential
  record Request(ModelFunction function, UUID organizationId, UUID courseCohortId,
      AiCallDomain domain, Source source) {
  }

  /**
   * Admission decision.
   *
   * @param reason outcome of the evaluation
   */
  record Decision(Reason reason) {

    /**
     * Tells whether the call may proceed.
     *
     * @return true when the reason is {@link Reason#ALLOWED}
     */
    public boolean allowed() {
      return reason == Reason.ALLOWED;
    }
  }

  /**
   * Evaluates the request without side effects.
   *
   * @param request admission request
   * @return the decision
   */
  Decision inspect(Request request);

  /**
   * Asks the platform's key and, for a code agent level, the teacher's.
   * @param gate gate that evaluates each request
   * @param system the level evaluated with the platform key
   * @return the resulting reason
   */
  static Reason reasonForLevel(FunctionGate gate, Request system) {
    Reason reason = gate.inspect(system).reason();
    if (reason == Reason.FUNCTION_TEACHER_KEY_ONLY && system.function() == ModelFunction.CODE_AGENT
        && system.domain() == AiCallDomain.ASSISTANT) {
      reason = gate.inspect(new Request(system.function(), system.organizationId(), system.courseCohortId(),
          system.domain(), Source.TEACHER)).reason();
    }
    return reason;
  }

  /**
   * Evaluates the request and rejects it when it is not allowed.
   *
   * @param request admission request
   */
  default void require(Request request) {
    Decision decision = inspect(request);
    String function = request.function().name().toLowerCase(java.util.Locale.ROOT);
    switch (decision.reason()) {
      case FUNCTION_DISABLED -> throw FunctionGateException.disabled(function);
      case FUNCTION_TEACHER_KEY_ONLY -> throw FunctionGateException.teacherKeyOnly(function);
      case MODERATOR_UNAVAILABLE -> throw FunctionGateException.moderatorUnavailable(function);
      default -> {
        // Allowed (or no model assigned, handled by the caller): nothing to reject.
      }
    }
  }
}
