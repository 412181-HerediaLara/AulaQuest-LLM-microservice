package ar.edu.utn.frc.tup.piv.llm.application.functiongate;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import org.springframework.stereotype.Service;

/** Resolves modes and the moderator dependency before dispatch. */
@Service
public class FunctionGateService implements FunctionGate {
  private final FunctionModePort modes;
  private final FunctionModelAssignmentPort assignments;
  private final OrganizationScopeContext organizations;

  public FunctionGateService(FunctionModePort modes, FunctionModelAssignmentPort assignments,
      OrganizationScopeContext organizations) {
    this.modes = modes;
    this.assignments = assignments;
    this.organizations = organizations;
  }

  @Override
  public Decision inspect(Request request) {
    if (!configurable(request.function())) {
      return new Decision(Reason.ALLOWED);
    }
    if (request.organizationId() == null) {
      // Sin organización no se puede leer ni el modo ni el moderador: se cierra (AC-11).
      return new Decision(request.function().tutorProfile()
          ? Reason.MODERATOR_UNAVAILABLE : Reason.FUNCTION_DISABLED);
    }
    try (var ignored = organizations.bindOrganization(request.organizationId())) {
      FunctionMode mode = mode(request, request.function());
      if (mode == FunctionMode.OFF) {
        return new Decision(Reason.FUNCTION_DISABLED);
      }
      if (mode == FunctionMode.TEACHER_KEY_ONLY
          && (request.domain() == AiCallDomain.ASSISTANT || request.source() != Source.TEACHER)) {
        return new Decision(Reason.FUNCTION_TEACHER_KEY_ONLY);
      }
      if (request.function().tutorProfile()
          && (mode(request, ModelFunction.MODERATOR) == FunctionMode.OFF
              || assignment(ModelFunction.MODERATOR, request).isEmpty())) {
        return new Decision(Reason.MODERATOR_UNAVAILABLE);
      }
      if (request.source() == Source.SYSTEM && assignment(request.function(), request).isEmpty()) {
        return new Decision(Reason.NO_MODEL_ASSIGNED);
      }
      return new Decision(Reason.ALLOWED);
    }
  }

  private java.util.Optional<ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration> assignment(
      ModelFunction function, Request request) {
    return assignments.findConfiguration(function, request.courseCohortId())
        .filter(config -> config.enabled() && config.modelDeploymentId() != null);
  }

  private FunctionMode mode(Request request, ModelFunction function) {
    return modes.find(request.organizationId(), function).map(FunctionModePort.Entry::mode)
        .orElse(FunctionMode.ORGANIZATION);
  }

  private boolean configurable(ModelFunction function) {
    return function == ModelFunction.TUTOR || function == ModelFunction.CODE_AGENT
        || function == ModelFunction.MODERATOR;
  }
}
