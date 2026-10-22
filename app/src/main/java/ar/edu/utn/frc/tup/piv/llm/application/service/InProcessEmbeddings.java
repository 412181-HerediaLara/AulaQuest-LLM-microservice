package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Dice si los embeddings de un curso corren en proceso (ONNX local, ADR-023):
 * sin proveedor externo ni costo, el RAG los usa aunque el curso no tenga IA,
 * para que el material quede indexado si después se la habilitan. */
@Service
public class InProcessEmbeddings {

  /** Clave del proveedor de embeddings en proceso ({@code provider-onnx-local}). */
  public static final String PROVIDER = "onnx-local";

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
      return configs.findConfiguration(ModelFunction.EMBEDDING, courseCohortId)
          .or(() -> configs.findConfiguration(ModelFunction.EMBEDDING))
          .filter(FunctionModelConfiguration::enabled)
          .flatMap(config -> deployments.byId(config.modelDeploymentId()))
          .map(deployment -> PROVIDER.equals(deployment.provider()))
          .orElse(false);
    } catch (RuntimeException e) {
      return false;
    }
  }
}
