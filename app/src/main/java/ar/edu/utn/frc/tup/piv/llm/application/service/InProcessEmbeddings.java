package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderKeys;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Dice si los embeddings de un curso corren en proceso (ONNX local, ADR-023):
 * sin proveedor externo ni costo, el RAG los usa aunque el curso no tenga IA,
 * para que el material quede indexado si después se la habilitan. */
@Service
public class InProcessEmbeddings {

  /** Registro del motivo por el que no se pudo verificar el modelo. */
  private static final Logger LOG = LoggerFactory.getLogger(InProcessEmbeddings.class);

  /** Clave del proveedor de embeddings en proceso compartida con el adaptador. */
  public static final String PROVIDER = ProviderKeys.ONNX_LOCAL;

  /** Configuración de la función embedding, global o por curso (ADR-027). */
  private final FunctionModelAssignmentPort configs;
  /** Deployments, de donde sale el proveedor asignado. */
  private final ModelDeploymentPort deployments;

  /** Fija la organización del curso cuando el hilo no trae ninguna (jobs
   * programados); {@code null} la deja tal cual llega. */
  private final RowOrganizationScope rows;

  /** @param configsParam configuración de la función embedding
   * @param deploymentsParam repositorio de deployments de modelo */
  public InProcessEmbeddings(FunctionModelAssignmentPort configsParam, ModelDeploymentPort deploymentsParam) {
    this(configsParam, deploymentsParam, null);
  }

  /** @param configsParam configuración de la función embedding
   * @param deploymentsParam repositorio de deployments de modelo
   * @param rowsParam organización del curso para hilos sin contexto */
  @Autowired
  public InProcessEmbeddings(
      FunctionModelAssignmentPort configsParam, ModelDeploymentPort deploymentsParam, RowOrganizationScope rowsParam) {
    this.configs = configsParam;
    this.deployments = deploymentsParam;
    this.rows = rowsParam;
  }

  /** Mismo criterio que {@link EmbeddingInvocationService}: el modelo del curso
   * y, si no lo personalizó, el global.
   * @param courseCohortId curso/cohorte consultado
   * @return true si su función embedding está habilitada y es ONNX local;
   *     false sin curso, sin asignación o si no se pudo consultar */
  public boolean forCourse(UUID courseCohortId) {
    if (courseCohortId == null) {
      return false;
    }
    try {
      // Un job programado no trae organización: la configuración es por
      // organización, así que se usa la del curso. Un request ya trae la suya.
      if (rows != null && OrganizationScopeContext.current().isEmpty()) {
        return rows.call(null, courseCohortId, () -> isInProcess(courseCohortId));
      }
      return isInProcess(courseCohortId);
    } catch (RuntimeException e) {
      // Fail-closed: sin dato se trata como externo y el RAG sigue el modo del
      // curso. Se registra para no ocultar una configuración rota.
      LOG.warn(
          "No se pudo verificar el modelo de embeddings en proceso [cohorte={}]: {}",
          courseCohortId,
          e.getMessage());
      return false;
    }
  }

  private boolean isInProcess(UUID courseCohortId) {
    return FunctionAvailabilityResolver.ORGANIZATION_ONLY.organization(FunctionAvailabilityResolver.query(
            ModelFunction.EMBEDDING, null, () -> configs.findConfiguration(ModelFunction.EMBEDDING, courseCohortId)
                .or(() -> configs.findConfiguration(ModelFunction.EMBEDDING))))
        .organizationConfig()
        .filter(FunctionModelConfiguration::enabled)
        .flatMap(config -> deployments.byId(config.modelDeploymentId()))
        .map(deployment -> PROVIDER.equals(deployment.provider()))
        .orElse(false);
  }
}
