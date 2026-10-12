package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;

/** Alta de una versión de política (POST /admin/moderation/policy/versions).
 * @param thresholds umbrales por proveedor
 * @param providerCategories severidad por categoría, por proveedor
 * @param categoryMap categoría del corpus a categoría del proveedor
 * @param reason motivo del alta */
public record ModerationPolicyVersionRequest(
    @NotNull(message = "thresholds is required")
        @JsonProperty("thresholds")
        Map<String, @Valid @NotNull Threshold> thresholds,
    @NotNull(message = "provider_categories is required")
        @JsonProperty("provider_categories")
        Map<String, Map<String, String>> providerCategories,
    @NotNull(message = "category_map is required")
        @JsonProperty("category_map")
        Map<String, String> categoryMap,
    @NotBlank(message = "reason is required")
        @Size(max = ModerationPolicyVersionRequest.MAX_REASON,
            message = "reason must be at most 500 characters")
        @JsonProperty("reason")
        String reason) {

  /** Longitud máxima del motivo. */
  static final int MAX_REASON = 500;

  /** Umbrales de un proveedor.
   * @param media score desde el que la severidad es MEDIUM
   * @param alta score desde el que la severidad es HIGH */
  public record Threshold(
      @NotNull(message = "media is required")
          @DecimalMin("0.0") @DecimalMax("1.0") @JsonProperty("media") Double media,
      @NotNull(message = "alta is required")
          @DecimalMin("0.0") @DecimalMax("1.0") @JsonProperty("alta") Double alta) {
  }
}
