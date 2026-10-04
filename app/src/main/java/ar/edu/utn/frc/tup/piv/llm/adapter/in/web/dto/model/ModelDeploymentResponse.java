package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.model;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

// DTO de frontera HTTP para ModelDeploymentSummary; componentes en snake_case.
public record ModelDeploymentResponse(
    UUID id,
    String provider,
    @JsonProperty("model_id") String modelId,
    @JsonProperty("model_version") String modelVersion,
    String state) {

  /**
   * @param summary despliegue de modelo del dominio.
   * @return el DTO de frontera con los nombres de cable en snake_case.
   */
  public static ModelDeploymentResponse from(ModelDeploymentSummary summary) {
    return new ModelDeploymentResponse(
        summary.id(), summary.provider(), summary.modelId(), summary.modelVersion(), summary.state());
  }

  /**
   * @param summaries despliegues de modelo del dominio.
   * @return los DTO de frontera equivalentes.
   */
  public static List<ModelDeploymentResponse> from(List<ModelDeploymentSummary> summaries) {
    return summaries.stream().map(ModelDeploymentResponse::from).toList();
  }
}
