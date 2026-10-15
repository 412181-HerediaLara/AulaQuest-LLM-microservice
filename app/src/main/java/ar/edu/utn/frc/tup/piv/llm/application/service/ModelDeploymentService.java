package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import java.util.List;
import org.springframework.stereotype.Service;

/** Servicio de aplicación para consultar despliegues de modelos habilitados. */
@Service
public class ModelDeploymentService {
  /** Repositorio de deployments de modelo. */
  private final ModelDeploymentPort repository;

  /**
   * @param repositoryParam repositorio de deployments de modelo
   */
  public ModelDeploymentService(ModelDeploymentPort repositoryParam) {
    this.repository = repositoryParam;
  }

  /**
   * @return los deployments de modelo actualmente habilitados
   */
  public List<ModelDeploymentSummary> listEnabledDeployments() {
    return repository.listEnabledDeployments();
  }

  /** @param courseCohortId curso
   * @return modelos globales habilitados y los de las keys del curso (ADR-027) */
  public List<ModelDeploymentSummary> listEnabledForCourse(java.util.UUID courseCohortId) {
    return repository.listEnabledForCourse(courseCohortId);
  }
}
