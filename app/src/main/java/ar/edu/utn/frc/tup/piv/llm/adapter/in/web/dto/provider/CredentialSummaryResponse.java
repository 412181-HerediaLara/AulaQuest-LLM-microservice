package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Tarjeta de un proveedor (ADR-027): datos, máscara de la key,
// "Cargada el / Rotada el", modelos registrados y "Usado por".
public record CredentialSummaryResponse(
    UUID id,
    @JsonProperty("provider_key") String providerKey,
    @JsonProperty("display_name") String displayName,
    Map<String, String> configuration,
    String mask,
    String state,
    @JsonProperty("created_at") Instant createdAt,
    @JsonProperty("rotated_at") Instant rotatedAt,
    List<Model> models,
    List<Usage> usage) {

  /** @param id modelo registrado
   * @param modelId modelo del proveedor
   * @param kind {@code chat}, {@code embedding} o {@code moderation} */
  public record Model(UUID id, @JsonProperty("model_id") String modelId, String kind) { }

  /** @param function función, por ejemplo {@code TUTOR}
   * @param role {@code principal}, {@code respaldo N} o {@code candidato}
   * @param deploymentId modelo registrado
   * @param modelId modelo del proveedor
   * @param courseCohortId curso que lo usa, o nulo si es la configuración global */
  public record Usage(
      String function, String role, @JsonProperty("deployment_id") UUID deploymentId,
      @JsonProperty("model_id") String modelId, @JsonProperty("course_cohort_id") UUID courseCohortId) { }
}
