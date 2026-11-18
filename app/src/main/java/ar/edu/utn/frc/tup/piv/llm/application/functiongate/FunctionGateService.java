package ar.edu.utn.frc.tup.piv.llm.application.functiongate;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Resolves modes and the moderator dependency before dispatch. */
@Service
public class FunctionGateService implements FunctionGate {
  /** Resolución de la organización, sin key personal. */
  private static final FunctionAvailabilityResolver ORGANIZATION = FunctionAvailabilityResolver.none();
  /** Stored organization modes. */
  private final FunctionModePort modes;
  /** Model assignment per function. */
  private final FunctionModelAssignmentPort assignments;
  /** Binder of the organization scope. */
  private final OrganizationScopeContext organizations;
  /** Effective course policies, when available. */
  private FunctionPolicyContext policies;

  /** @param policyContext effective policy resolver */
  @Autowired(required = false)
  public void setPolicyContext(FunctionPolicyContext policyContext) {
    this.policies = policyContext;
  }

  /**
   * Creates the gate.
   *
   * @param modePort stored organization modes
   * @param assignmentPort model assignment per function
   * @param organizationScope binder of the organization scope
   */
  public FunctionGateService(FunctionModePort modePort, FunctionModelAssignmentPort assignmentPort,
      OrganizationScopeContext organizationScope) {
    this.modes = modePort;
    this.assignments = assignmentPort;
    this.organizations = organizationScope;
  }

  /** {@inheritDoc} */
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
      if (mode == FunctionMode.TEACHER_KEY_ONLY && !teacherKeyOnlyAdmits(request)) {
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
    // Lo habilitado lo decide la política (ADR-032).
    return ORGANIZATION.organization(FunctionAvailabilityResolver.query(function, null,
        () -> assignments.findConfiguration(function, request.courseCohortId()))).organizationConfig()
        .filter(config -> config.modelDeploymentId() != null);
  }

  // Con curso manda su excepción activa, igual que al rutear el modelo
  // (FunctionPolicyContext); sin curso, el modo de la organización.
  private FunctionMode mode(Request request, ModelFunction function) {
    if (request.courseCohortId() != null && policies != null) {
      return switch (policies.policy(request.organizationId(), request.courseCohortId(), function).mode()) {
        case ORGANIZATION -> FunctionMode.ORGANIZATION;
        case TEACHER_KEY_ONLY -> FunctionMode.TEACHER_KEY_ONLY;
        case OFF -> FunctionMode.OFF;
      };
    }
    return modes.find(request.organizationId(), function).map(FunctionModePort.Entry::mode)
        .orElse(FunctionMode.ORGANIZATION);
  }

  // TEACHER_KEY_ONLY: el Agente de código en el asistente sale con la key del
  // alumno (si la política del curso la admite) o con la del docente; la
  // organización entra solo por el respaldo de la política, nunca por acá.
  // Fuera del asistente, solo la key del docente.
  private static boolean teacherKeyOnlyAdmits(Request request) {
    if (request.function() == ModelFunction.CODE_AGENT && request.domain() == AiCallDomain.ASSISTANT) {
      return request.source() != Source.SYSTEM;
    }
    return request.domain() != AiCallDomain.ASSISTANT && request.source() == Source.TEACHER;
  }

  private boolean configurable(ModelFunction function) {
    return function == ModelFunction.TUTOR || function == ModelFunction.CODE_AGENT
        || function == ModelFunction.MODERATOR;
  }
}
