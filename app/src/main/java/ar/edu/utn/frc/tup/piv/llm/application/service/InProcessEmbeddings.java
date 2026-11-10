package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderKeys;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

  /** @param configsParam configuración de la función embedding
   * @param deploymentsParam repositorio de deployments de modelo */
  public InProcessEmbeddings(FunctionModelAssignmentPort configsParam, ModelDeploymentPort deploymentsParam) {
    this.configs = configsParam;
    this.deployments = deploymentsParam;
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
      return FunctionAvailabilityResolver.ORGANIZATION_ONLY.organization(FunctionAvailabilityResolver.query(
              ModelFunction.EMBEDDING, null, () -> configs.findConfiguration(ModelFunction.EMBEDDING, courseCohortId)
                  .or(() -> configs.findConfiguration(ModelFunction.EMBEDDING))))
          .organizationConfig()
          .flatMap(config -> deployments.byId(config.modelDeploymentId()))
          .map(deployment -> PROVIDER.equals(deployment.provider()))
          .orElse(false);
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
}
