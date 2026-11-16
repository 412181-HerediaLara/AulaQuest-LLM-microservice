package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** "Mismo modelo" de los evaluadores (decisión D2): una key personal sirve a
 * un evaluador solo si es el modelo que ya calibró la administración para el
 * curso, el evaluador activo. Igualdad de key (protocolo), host de destino,
 * modelo y versión del modelo. La calibración no se toca. */
@Service
public class EvaluatorModelEquivalence {
  /** Campo de la configuración pública de la key con el destino. */
  private static final String BASE_URL = "baseUrl";

  /** Qué modelo atiende el evaluador, del curso o global. */
  private final FunctionModelAssignmentPort configs;
  /** Despliegues de modelo. */
  private final ModelDeploymentPort deployments;
  /** Key de cada modelo. */
  private final CourseModelAssignmentPort models;
  /** Configuración pública de cada key. */
  private final ProviderCredentialPort credentials;

  /** @param configsParam qué modelo atiende el evaluador
   * @param deploymentsParam despliegues de modelo
   * @param modelsParam key de cada modelo
   * @param credentialsParam configuración pública de cada key */
  public EvaluatorModelEquivalence(FunctionModelAssignmentPort configsParam, ModelDeploymentPort deploymentsParam,
      CourseModelAssignmentPort modelsParam, ProviderCredentialPort credentialsParam) {
    this.configs = configsParam;
    this.deployments = deploymentsParam;
    this.models = modelsParam;
    this.credentials = credentialsParam;
  }

  /** @param course curso
   * @param candidate modelo de la key personal
   * @return si es el mismo modelo que el evaluador activo del curso */
  public boolean sameAsActive(UUID course, UUID candidate) {
    return active(course).flatMap(this::identity)
        .map(expected -> identity(candidate).filter(expected::equals).isPresent()).orElse(false);
  }

  /** @param course curso
   * @return el modelo del evaluador activo del curso, si hay uno habilitado */
  public Optional<String> activeModelId(UUID course) {
    return active(course).flatMap(deployments::byId).map(ModelDeploymentSummary::modelId);
  }

  private Optional<UUID> active(UUID course) {
    return FunctionAvailabilityResolver.ORGANIZATION_ONLY.organization(FunctionAvailabilityResolver.query(
            ModelFunction.EVALUATOR, null, () -> configs.findConfiguration(ModelFunction.EVALUATOR, course)
                .or(() -> configs.findConfiguration(ModelFunction.EVALUATOR))))
        .organizationConfig().map(config -> config.modelDeploymentId());
  }

  private Optional<Identity> identity(UUID deploymentId) {
    var deployment = deployments.byId(deploymentId);
    var credentialId = models.candidates(List.of(deploymentId)).stream().findFirst()
        .map(CourseModelAssignmentPort.Candidate::credentialId);
    if (deployment.isEmpty() || credentialId.isEmpty()) {
      return Optional.empty();
    }
    var credential = credentials.get(credentialId.get());
    if (credential.isEmpty()) {
      return Optional.empty();
    }
    var found = deployment.get();
    return Optional.of(new Identity(lower(credential.get().providerKey()),
        host(credential.get().configuration().get(BASE_URL)), found.modelId(), found.modelVersion()));
  }

  private static String lower(String text) {
    return text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
  }

  // Dos keys con la misma URL base y distinto path apuntan al mismo destino.
  private static String host(String baseUrl) {
    if (baseUrl == null || baseUrl.isBlank()) {
      return "";
    }
    try {
      String host = URI.create(baseUrl.trim()).getHost();
      return host == null ? lower(baseUrl) : lower(host);
    } catch (IllegalArgumentException invalid) {
      return lower(baseUrl);
    }
  }

  /** @param providerKey protocolo de la key
   * @param host destino de la key
   * @param modelId modelo en el proveedor
   * @param modelVersion versión del modelo */
  private record Identity(String providerKey, String host, String modelId, String modelVersion) { }
}
