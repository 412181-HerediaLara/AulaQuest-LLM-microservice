package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelAssignmentPersistenceException;
import ar.edu.utn.frc.tup.piv.llm.application.model.AssignmentWarning;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelAssignmentCandidatePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModerationClassifierKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
  /** Param con la función de la asignación. */
  private static final String FUNCTION = "function";
  /** Param con el tipo de modelo que espera la función. */
  private static final String EXPECTED_KIND = "expectedKind";
  /** Repositorio de asignaciones principales. */
  private final FunctionModelAssignmentPort configs;
  /** Repositorio de candidatos y dueño del lock. */
  private final ModelAssignmentCandidatePort candidates;
  /** Puerto de lectura de cadena. */
  private final ModelCandidateChainPort chains;
  /** Registro de providers instalados. */
  private final ProviderAvailabilityPort providers;
  /** Cursos que el cambio del evaluador global deja fijados y avisados. */
  private final CourseEvaluatorNoticePort notices;
  /** Aviso a los cursos calibrados cuando cambia el segundo evaluador o el
   * árbitro; nulo si no está cableado. */
  private EvaluationTeamChangeNotifier teamChanges;
  /** Exige tool calling verificado a las funciones que envían herramientas; nulo
   * si no está cableado. */
  private ToolCallingGuard toolGuard;

  /** @param configsParam repositorio de asignaciones
   * @param candidatesParam repositorio de candidatos
   * @param chainsParam repositorio de cadena de candidatos
   * @param providersParam registro de providers
   * @param noticesParam avisos a los cursos al cambiar el evaluador global */
  public ModelAssignmentService(FunctionModelAssignmentPort configsParam,
      ModelAssignmentCandidatePort candidatesParam, ModelCandidateChainPort chainsParam,
      ProviderAvailabilityPort providersParam, CourseEvaluatorNoticePort noticesParam) {
    this.configs = configsParam;
    this.candidates = candidatesParam;
    this.chains = chainsParam;
    this.providers = providersParam;
    this.notices = noticesParam;
  }

  /** @param teamChangesParam aviso de cambio del equipo */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setTeamChanges(EvaluationTeamChangeNotifier teamChangesParam) {
    this.teamChanges = teamChangesParam;
  }

  /** @param toolGuardParam verificación de tool calling de las funciones
   *     con herramientas */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setToolCallingGuard(ToolCallingGuard toolGuardParam) {
    this.toolGuard = toolGuardParam;
  }

  private void requireToolCalling(ModelFunction function, List<UUID> ids) {
    if (toolGuard != null) {
      toolGuard.require(function, ids);
    }
  }

  /** Resultado de una asignación global.
   * @param warning advertencia que no bloquea, o nulo */
  public record Outcome(AssignmentWarning warning) { }

  /** El evaluador global nuevo rige solo para los cursos que aún no usan IA:
   * los que ya la usan quedan con el anterior y reciben un aviso.
   * @param function función que cambió
   * @param previous principal anterior, si había
   * @param principalId principal nuevo
   * @param actor quién lo cambió */
  private void keepCoursesOnPreviousEvaluator(
      ModelFunction function, Optional<UUID> previous, UUID principalId, CallerIdentity actor) {
    if (function == ModelFunction.EVALUATOR && previous.isPresent()
        && !previous.get().equals(principalId)) {
      notices.pinAndNotify(previous.get(), principalId, actor.delegatedUserId());
    }
  }

  /** Reemplaza el principal legacy y elimina los respaldos opcionales.
   * @param function función objetivo
   * @param principalId id del deployment
   * @param actor llamador
   * @return la advertencia de familia si asignó el segundo evaluador de la misma
   *     familia que el principal; sin advertencia no hay nada que informar */
  @Transactional
  public Outcome replaceSingle(ModelFunction function, UUID principalId, CallerIdentity actor) {
    try {
      candidates.lock(function);
      var deployments = candidates.lockDeployments(List.of(principalId));
      if (deployments.isEmpty()) {
        // Sin esto fallaba la clave foránea y respondía 503, como una caída.
        throw deploymentNotFound("El modelo no existe", principalId);
      }
      rejectCourseModels(deployments);
      checkKinds(function, deployments);
      checkClassifiers(function, List.of(principalId));
      requireToolCalling(function, List.of(principalId));
      Optional<UUID> previous = configs.findDeploymentId(function);
      configs.upsert(function, principalId, actor);
      candidates.deleteBackups(function);
      keepCoursesOnPreviousEvaluator(function, previous, principalId, actor);
      if (teamChanges == null) {
        return new Outcome(null);
      }
      teamChanges.globalChanged(function, previous.orElse(null), principalId);
      return new Outcome(teamChanges.globalWarning(function, principalId));
    } catch (DataAccessException exception) {
      throw new ModelAssignmentPersistenceException(exception);
    }
  }

  /** Carga la cadena administrativa sin exponer la causa JDBC al controlador.
   * Una función sin modelo asignado es un estado de configuración, no una falla
   * de persistencia: devuelve vacío. Una {@code DataAccessException} real sigue
   * siendo una falla de storage.
   * @param function función consultada.
   * @return cadena configurada, o vacío si la función no tiene asignación. */
  public Optional<ModelCandidateChainPort.RuntimeChain> load(ModelFunction function) {
    try {
      return Optional.of(chains.loadRuntime(function));
    } catch (FunctionModelNotAssignedException unassigned) {
      return Optional.empty();
    } catch (DataAccessException exception) {
      throw new ModelAssignmentPersistenceException(exception);
    }
  }

  /** Borra la asignación global y sus respaldos: la función queda sin modelo
   * (el agente, apagado; ya no vuelve al del Tutor). Solo la ruta del agente
   * lo usa: el evaluador no se resetea, se reemplaza, y ese camino ya fija y avisa
   * a los cursos con IA.
   * @param function función a resetear */
  @Transactional
  public void resetGlobal(ModelFunction function) {
    try {
      candidates.lock(function);
      configs.delete(function);
      candidates.deleteBackups(function);
    } catch (DataAccessException exception) {
      throw new ModelAssignmentPersistenceException(exception);
    }
  }

  /** Reemplaza atómicamente la cadena de una función que admite respaldos.
   * @param function función objetivo
   * @param principalId id del principal
   * @param backups respaldos ordenados
   * @param actor llamador
   * @return configuración persistida */
  @Transactional
  public CandidateConfiguration replaceCandidates(
      ModelFunction function, UUID principalId, List<Backup> backups, CallerIdentity actor) {
    validateChainFunction(function);
    if (backups == null || backups.stream().anyMatch(java.util.Objects::isNull)) {
      throw chainSizeInvalid(function);
    }
    var orderedBackups = backups.stream().sorted(Comparator.comparingInt(Backup::priority)).toList();
    validateIds(function, principalId, orderedBackups);
    if (orderedBackups.size() > function.maxBackups()) {
      throw new CodedException(CatalogCodes.LLM_CHAIN_SIZE_INVALID,
          "La función admite hasta " + function.maxBackups() + " respaldos",
          Map.of("min", 1, "max", function.maxBackups()));
    }
    try {
      candidates.lock(function);
      var ids = new ArrayList<UUID>();
      ids.add(principalId);
      orderedBackups.stream().map(Backup::modelDeploymentId).forEach(ids::add);
      checkKinds(function, validateDeployments(ids));
      checkClassifiers(function, ids);
      requireToolCalling(function, ids);
      Optional<UUID> previous = configs.findDeploymentId(function);
      configs.upsertPreservingEnabled(function, principalId, actor);
      keepCoursesOnPreviousEvaluator(function, previous, principalId, actor);
      candidates.deleteBackups(function);
      orderedBackups.forEach(
          backup -> candidates.insertBackup(function, backup.priority(), backup.modelDeploymentId()));
      return new CandidateConfiguration(function, configs.enabled(function), principalId, orderedBackups);
    } catch (DataAccessException exception) {
      throw new ModelAssignmentPersistenceException(exception);
    }
  }

  private void validateChainFunction(ModelFunction function) {
    if (!function.supportsBackups()) {
      throw new CodedException(CatalogCodes.LLM_CHAIN_FUNCTION_NOT_SUPPORTED,
          "La función no admite cadena de candidatos",
          Map.of(FUNCTION, function.name()));
    }
  }

  /** El Round Robin de moderación solo sabe llamar a sus clasificadores, y
   * dos del mismo tipo compartirían breaker y umbrales. Al revés, un
   * clasificador no responde como chat ni como embeddings.
   * @param function función objetivo
   * @param ids principal y respaldos, en orden */
  private void checkClassifiers(ModelFunction function, List<UUID> ids) {
    if (function != ModelFunction.SOCIAL_MODERATION) {
      if (ids.stream().anyMatch(id -> classifierKind(id).filter(k -> k != ModerationClassifierKind.JEV).isPresent())) {
        throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
            "Un clasificador de moderación solo sirve para la moderación social",
            Map.of(FUNCTION, function.name(), EXPECTED_KIND, "chat"));
      }
      return;
    }
    var kinds = new HashSet<ModerationClassifierKind>();
    for (UUID id : ids) {
      Optional<ModerationClassifierKind> kind = classifierKind(id);
      if (kind.isEmpty()) {
        throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
            "La moderación social solo admite clasificadores de moderación",
            Map.of(FUNCTION, function.name(), EXPECTED_KIND, "moderation"));
      }
      if (!kinds.add(kind.get())) {
        throw new CodedException(CatalogCodes.LLM_CHAIN_CLASSIFIERS_NOT_DISTINCT,
            "El principal y el respaldo tienen que ser clasificadores distintos",
            Map.of(FUNCTION, function.name()));
      }
    }
  }

  private Optional<ModerationClassifierKind> classifierKind(UUID id) {
    var live = chains.readLive(id);
    return live == null ? Optional.empty() : ModerationClassifierKind.of(live.modelId());
  }

  private static void validateIds(ModelFunction function, UUID principalId, List<Backup> backups) {
    if (principalId == null || backups == null || backups.size() > function.maxBackups()) {
      throw chainSizeInvalid(function);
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

  private List<ModelAssignmentCandidatePort.AdminDeployment> validateDeployments(List<UUID> ids) {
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
    return deployments;
  }

  // Misma regla que la asignación por curso (DeploymentKindRule).
  private void checkKinds(ModelFunction function,
      List<ModelAssignmentCandidatePort.AdminDeployment> deployments) {
    for (var deployment : deployments) {
      var live = chains.readLive(deployment.id());
      String modelId = live == null ? null : live.modelId();
      DeploymentKindRule.check(function, deployment.kind(), modelId);
    }
  }

  // ADR-027: la key de un curso no puede terminar usándose en toda la
  // plataforma.
  private static void rejectCourseModels(List<ModelAssignmentCandidatePort.AdminDeployment> deployments) {
    // 2026-10-21: la key personal de un docente nunca es de la plataforma.
    for (var deployment : deployments) {
      if (deployment.credentialOwnerId() != null) {
        throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_FOREIGN_SCOPE,
            "Un modelo de la key personal de un docente no se puede asignar globalmente",
            Map.of(DEPLOYMENT_ID, deployment.id()));
      }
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

  private static CodedException chainSizeInvalid(ModelFunction function) {
    return new CodedException(CatalogCodes.LLM_CHAIN_SIZE_INVALID,
        "La cadena admite hasta " + function.maxBackups() + " respaldos",
        Map.of("min", 1, "max", function.maxBackups()));
  }

  private static boolean same(String left, String right) {
    return left != null && right != null && left.equalsIgnoreCase(right);
  }

  public record Backup(UUID modelDeploymentId, int priority) { }

  public record CandidateConfiguration(ModelFunction function, boolean enabled, UUID principalModelDeploymentId,
                                       List<Backup> backups) { }
}
