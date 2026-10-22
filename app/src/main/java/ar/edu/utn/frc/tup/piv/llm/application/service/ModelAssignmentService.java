package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelAssignmentPersistenceException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelAssignmentCandidatePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;
import org.springframework.dao.DataAccessException;

/** Reemplazo administrativo atómico de la cadena de candidatos de una función. */
@Service
public class ModelAssignmentService {
  /** Param con el modelo que originó la falla. */
  private static final String DEPLOYMENT_ID = "deploymentId";
  /** Largo máximo de la cadena: el principal y dos respaldos. */
  private static final int MAX_CHAIN = 3;
  /** Repositorio de asignaciones principales. */
  private final FunctionModelAssignmentPort configs;
  /** Repositorio de candidatos y dueño del lock. */
  private final ModelAssignmentCandidatePort candidates;
  /** Puerto de lectura de cadena. */
  private final ModelCandidateChainPort chains;
  /** Registro de providers instalados. */
  private final ProviderAvailabilityPort providers;

  /** @param configsParam repositorio de asignaciones
   * @param candidatesParam repositorio de candidatos
   * @param chainsParam repositorio de cadena de candidatos
   * @param providersParam registro de providers */
  public ModelAssignmentService(FunctionModelAssignmentPort configsParam,
      ModelAssignmentCandidatePort candidatesParam, ModelCandidateChainPort chainsParam,
      ProviderAvailabilityPort providersParam) {
    this.configs = configsParam;
    this.candidates = candidatesParam;
    this.chains = chainsParam;
    this.providers = providersParam;
  }

  /** Reemplaza el principal legacy y elimina los respaldos opcionales.
   * @param function función objetivo
   * @param principalId id del deployment
   * @param actor llamador */
  @Transactional
  public void replaceSingle(ModelFunction function, UUID principalId, CallerIdentity actor) {
    try {
      candidates.lock(function);
      var deployments = candidates.lockDeployments(List.of(principalId));
      if (deployments.isEmpty()) {
        // Sin esto fallaba la clave foránea y respondía 503, como una caída.
        throw deploymentNotFound("El modelo no existe", principalId);
      }
      rejectCourseModels(deployments);
      configs.upsert(function, principalId, actor);
      candidates.deleteBackups(function);
    } catch (DataAccessException exception) {
      throw new ModelAssignmentPersistenceException(exception);
    }
  }

  /** Carga la cadena administrativa sin exponer la causa JDBC al controlador.
   * @param function función consultada.
   * @return cadena configurada. */
  public ModelCandidateChainPort.RuntimeChain load(ModelFunction function) {
    try {
      return chains.loadRuntime(function);
    } catch (DataAccessException exception) {
      throw new ModelAssignmentPersistenceException(exception);
    }
  }

  /** Reemplaza atómicamente la cadena de TUTOR.
   * @param function función objetivo
   * @param principalId id del principal
   * @param backups respaldos ordenados
   * @param actor llamador
   * @return configuración persistida */
  @Transactional
  public CandidateConfiguration replaceCandidates(
      ModelFunction function, UUID principalId, List<Backup> backups, CallerIdentity actor) {
    validateTutor(function);
    if (backups == null || backups.stream().anyMatch(java.util.Objects::isNull)) {
      throw chainSizeInvalid();
    }
    var orderedBackups = backups.stream().sorted(Comparator.comparingInt(Backup::priority)).toList();
    validateIds(principalId, orderedBackups);
    try {
      candidates.lock(function);
      var ids = new ArrayList<UUID>();
      ids.add(principalId);
      orderedBackups.stream().map(Backup::modelDeploymentId).forEach(ids::add);
      validateDeployments(ids);
      configs.upsertPreservingEnabled(function, principalId, actor);
      candidates.deleteBackups(function);
      orderedBackups.forEach(
          backup -> candidates.insertBackup(function, backup.priority(), backup.modelDeploymentId()));
      return new CandidateConfiguration(function, configs.enabled(function), principalId, orderedBackups);
    } catch (DataAccessException exception) {
      throw new ModelAssignmentPersistenceException(exception);
    }
  }

  private void validateTutor(ModelFunction function) {
    if (function != ModelFunction.TUTOR) {
      throw new CodedException(CatalogCodes.LLM_CHAIN_BACKUPS_TUTOR_ONLY,
          "La cadena de candidatos solo está disponible para TUTOR", Map.of("function", function.name()));
    }
  }

  private static void validateIds(UUID principalId, List<Backup> backups) {
    if (principalId == null || backups == null || backups.size() > 2) {
      throw chainSizeInvalid();
    }
    var ids = new HashSet<UUID>();
    if (!ids.add(principalId)) {
      throw new CodedException(CatalogCodes.LLM_CHAIN_DUPLICATE, "El deployment no puede repetirse");
    }
    for (int index = 0; index < backups.size(); index++) {
      Backup backup = backups.get(index);
      if (backup == null || backup.modelDeploymentId() == null || backup.priority() != index + 1
          || !ids.add(backup.modelDeploymentId())) {
        throw new CodedException(CatalogCodes.LLM_CHAIN_PRIORITIES_INVALID,
            "Los backups deben usar prioridades contiguas y deployments únicos");
      }
    }
  }

  private void validateDeployments(List<UUID> ids) {
    var sorted = ids.stream().sorted().toList();
    var deployments = candidates.lockDeployments(sorted);
    if (deployments.size() != sorted.size()) {
      var found = deployments.stream()
          .map(ModelAssignmentCandidatePort.AdminDeployment::id).collect(Collectors.toSet());
      UUID missing = sorted.stream().filter(id -> !found.contains(id)).findFirst().orElse(sorted.getFirst());
      throw deploymentNotFound("El deployment no existe", missing);
    }
    var credentials = new HashSet<UUID>();
    for (var deployment : deployments) {
      if (!"ENABLED".equals(deployment.deploymentState()) || !"ACTIVE".equals(deployment.credentialState())
          || !same(deployment.providerKey(), deployment.credentialProviderKey())) {
        throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_DISABLED, "El deployment no es elegible",
            Map.of(DEPLOYMENT_ID, deployment.id()));
      }
      if (!providers.isInstalled(deployment.providerKey())) {
        throw new CodedException(CatalogCodes.LLM_PROVIDER_NOT_INSTALLED,
            "El provider del deployment no está instalado", Map.of("providerKey", deployment.providerKey()));
      }
      rejectCourseModels(List.of(deployment));
      // ADR-027: proveedor = credencial; Groq y OpenRouter son distintos.
      if (!credentials.add(deployment.credentialId())) {
        throw new CodedException(CatalogCodes.LLM_CHAIN_PROVIDERS_NOT_DISTINCT,
            "Los candidatos TUTOR deben usar providers distintos");
      }
    }
  }

  // ADR-027: la key de un curso no puede terminar usándose en toda la plataforma.
  private static void rejectCourseModels(List<ModelAssignmentCandidatePort.AdminDeployment> deployments) {
    for (var deployment : deployments) {
      if (deployment.credentialCourseId() != null) {
        throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_FOREIGN_SCOPE,
            "Un modelo de la clave de un curso no se puede asignar globalmente",
            Map.of(DEPLOYMENT_ID, deployment.id()));
      }
    }
  }

  private static CodedException deploymentNotFound(String detail, UUID id) {
    return new CodedException(CatalogCodes.LLM_DEPLOYMENT_NOT_FOUND, detail, Map.of(DEPLOYMENT_ID, id));
  }

  private static CodedException chainSizeInvalid() {
    return new CodedException(CatalogCodes.LLM_CHAIN_SIZE_INVALID,
        "La cadena debe tener entre uno y tres candidatos", Map.of("min", 1, "max", MAX_CHAIN));
  }

  private static boolean same(String left, String right) {
    return left != null && right != null && left.equalsIgnoreCase(right);
  }

  public record Backup(UUID modelDeploymentId, int priority) { }

  public record CandidateConfiguration(ModelFunction function, boolean enabled, UUID principalModelDeploymentId,
                                       List<Backup> backups) { }
}
