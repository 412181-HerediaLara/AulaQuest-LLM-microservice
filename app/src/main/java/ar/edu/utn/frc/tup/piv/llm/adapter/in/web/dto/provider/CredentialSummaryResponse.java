package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.KeyFundsResponse;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Tarjeta de un proveedor (ADR-027): datos, máscara de la key,
// "Cargada el / Rotada el", modelos registrados, "Usado por" y su saldo
// aproximado.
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
    List<Usage> usage,
    // Saldo aproximado de la key (2026-10-23); nulo si no se calcula.
    KeyFundsResponse funds) {

  /** @param id modelo registrado
   * @param modelId modelo del proveedor
   * @param kind {@code chat}, {@code embedding} o {@code moderation}
   * @param limitsCertified si tiene ventana certificada
   * @param limitsSource PROVIDER, MANUAL o nulo */
  public record Model(UUID id, @JsonProperty("model_id") String modelId, String kind,
      @JsonProperty("limits_certified") boolean limitsCertified,
      @JsonProperty("limits_source") String limitsSource) {
    /** Modelo sin límites certificados.
     * @param idParam modelo registrado
     * @param modelIdParam modelo del proveedor
     * @param kindParam tipo del modelo */
    public Model(UUID idParam, String modelIdParam, String kindParam) {
      this(idParam, modelIdParam, kindParam, false, null);
    }

    /** Modelo con el origen de sus límites certificados.
     * @param idParam modelo registrado
     * @param modelIdParam modelo del proveedor
     * @param kindParam tipo del modelo
     * @param source PROVIDER, MANUAL o nulo
     * @return el modelo, con limits_certified derivado */
    public static Model withLimits(
        UUID idParam, String modelIdParam, String kindParam, String source) {
      return new Model(idParam, modelIdParam, kindParam, source != null, source);
    }
  }

  /** @param function función, por ejemplo {@code TUTOR}
   * @param role {@code principal}, {@code respaldo N} o {@code candidato}
   * @param deploymentId modelo registrado
   * @param modelId modelo del proveedor
   * @param courseCohortId curso que lo usa, o nulo si es la configuración global */
  public record Usage(
      String function, String role, @JsonProperty("deployment_id") UUID deploymentId,
      @JsonProperty("model_id") String modelId, @JsonProperty("course_cohort_id") UUID courseCohortId) { }
}
