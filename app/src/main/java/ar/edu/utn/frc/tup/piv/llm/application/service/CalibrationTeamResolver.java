package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Resuelve qué deployments responden por B y por el árbitro en un curso, con la
 * misma regla de asignación que el resto de las funciones: la del curso si la
 * personalizó, si no la global. Un miembro no habilitado, sin credencial activa
 * o inexistente cuenta como no asignado. */
@Component
class CalibrationTeamResolver {
  /** Logger. */
  private static final Logger LOG = LoggerFactory.getLogger(CalibrationTeamResolver.class);
  /** Estado de un deployment que puede responder. */
  private static final String ENABLED = "ENABLED";
  /** Estado de una credencial que puede responder. */
  private static final String ACTIVE = "ACTIVE";
  /** Asignaciones de modelo por función. */
  private final FunctionModelAssignmentPort assignments;
  /** Deployments. */
  private final ModelDeploymentPort deployments;
  /** Credenciales. */
  private final CalibrationCredentialPort credentials;
  /** Capacidades de los modelos. */
  private final CalibrationProviderPort provider;

  CalibrationTeamResolver(FunctionModelAssignmentPort assignmentsParam, ModelDeploymentPort deploymentsParam,
      CalibrationCredentialPort credentialsParam, CalibrationProviderPort providerParam) {
    this.assignments = assignmentsParam;
    this.deployments = deploymentsParam;
    this.credentials = credentialsParam;
    this.provider = providerParam;
  }

  /** @param courseId curso de la calibración, o {@code null} si es institucional
   * @return el equipo reunido; los miembros sin asignar quedan nulos */
  CalibrationTeam resolve(UUID courseId) {
    return new CalibrationTeam(member(ModelFunction.EVALUATOR_B, courseId),
        member(ModelFunction.EVALUATOR_ARBITER, courseId));
  }

  private CalibrationTeam.Member member(ModelFunction function, UUID courseId) {
    try {
      return FunctionAvailabilityResolver.ORGANIZATION_ONLY.organization(FunctionAvailabilityResolver.query(
              function, null, () -> assignments.findConfiguration(function, courseId)))
          .organizationConfig()
          .filter(configuration -> configuration.modelDeploymentId() != null)
          .flatMap(configuration -> usable(configuration.modelDeploymentId()))
          .orElse(null);
    } catch (RuntimeException failure) {
      // Sin poder leer la asignación el miembro cuenta como no asignado: la
      // calibración corre con A solo y lo deja dicho, en vez de fallar.
      LOG.warn("No se pudo resolver {} para el equipo de la calibración [tipo={}]", function,
          failure.getClass().getSimpleName());
      return null;
    }
  }

  private Optional<CalibrationTeam.Member> usable(UUID deploymentId) {
    var summary = deployments.byId(deploymentId).filter(found -> ENABLED.equals(found.state()));
    var credentialId = deployments.credentialOf(deploymentId);
    if (summary.isEmpty() || credentialId.isEmpty()) {
      return Optional.empty();
    }
    return credentials.get(credentialId.get())
        .filter(credential -> ACTIVE.equals(credential.status().state()))
        .map(credential -> new CalibrationTeam.Member(deploymentId, credential, credential.identity().providerKey(),
            summary.get().modelId(), summary.get().modelVersion(),
            provider.capabilitiesFor(credential.identity().providerKey(), summary.get().modelId())));
  }
}
