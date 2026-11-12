package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialPrefetchPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// Qué key usa cada llamada y qué eligió el curso, para el Gateway (HU 10086,
// 10088 y 10113). Separado de ModelInvocationService para no sumarle ramas.
/** Key de cada modelo, elección del curso y precarga de la key del tutor. */
final class CourseKeyRouting {
  /** Registro de la precarga sin cadena. */
  private static final Logger LOG = LoggerFactory.getLogger(CourseKeyRouting.class);

  /** Configuración por función, global y del curso. */
  private final FunctionModelAssignmentPort configs;

  /** Modelos registrados y su key. */
  private final ModelDeploymentPort deployments;

  /** Cadenas del tutor, si el recorrido TUTOR está armado. */
  private final Optional<ModelCandidateChainPort> chains;

  /** Precarga de keys, si está disponible. */
  private final Optional<CredentialPrefetchPort> prefetch;

  /** @param configsParam configuración por función
   * @param deploymentsParam modelos registrados
   * @param chainsParam cadenas del tutor
   * @param prefetchParam precarga de keys */
  CourseKeyRouting(FunctionModelAssignmentPort configsParam, ModelDeploymentPort deploymentsParam,
      Optional<ModelCandidateChainPort> chainsParam, Optional<CredentialPrefetchPort> prefetchParam) {
    this.configs = configsParam;
    this.deployments = deploymentsParam;
    this.chains = chainsParam;
    this.prefetch = prefetchParam;
  }

  /** @param deployment modelo de la llamada
   * @return su key, o {@code null} si no se conoce */
  UUID credentialOf(ModelDeploymentSummary deployment) {
    return deployment == null ? null : deployments.credentialOf(deployment.id()).orElse(null);
  }

  // ADR-027: si el curso eligió el modelo, una falla no cae a lo global.
  /** @param function función de la llamada
   * @return si el curso de la llamada eligió su propio modelo */
  boolean courseChose(ModelFunction function) {
    UUID course = AiCallScope.current().courseCohortId();
    return course != null && configs.courseOverrides(function, course);
  }

  // HU 10088: la key del principal se lee antes de que corra el plazo del
  // tutor; si falla, la llamada real informa el error.
  /** Precarga la key del principal de la cadena de la función (curso o global).
   * @param function función del perfil TUTOR cuya cadena se precarga */
  void prefetchTutorKey(ModelFunction function) {
    if (prefetch.isEmpty() || chains.isEmpty()) {
      return;
    }
    UUID course = AiCallScope.current().courseCohortId();
    try {
      var chain = course == null ? chains.get().loadRuntime(function)
          : chains.get().loadRuntime(function, course);
      chain.candidates().stream().findFirst()
          .ifPresent(candidate -> prefetch.get().prefetch(candidate.credentialId()));
    } catch (FunctionModelNotAssignedException | IllegalStateException
        | org.springframework.dao.DataAccessException unassigned) {
      LOG.debug("Sin cadena {} para precargar la key", function);
    }
  }
}
