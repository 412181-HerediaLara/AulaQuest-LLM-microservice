package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

// DTO de frontera HTTP para Deployment; componentes en snake_case.
public record DeploymentResponse(
    UUID id,
    @JsonProperty("credential_id") UUID credentialId,
    @JsonProperty("provider_key") String providerKey,
    @JsonProperty("credential_name") String credentialName,
    @JsonProperty("model_id") String modelId,
    String state,
    @JsonProperty("created_at") Instant createdAt,
    @JsonProperty("candidate_slot") Integer candidateSlot,
    @JsonProperty("chat_verified_at") Instant chatVerifiedAt,
    Map<String, String> capabilities,
    @JsonProperty("limits_certified") boolean limitsCertified,
    @JsonProperty("limits_source") String limitsSource) {

  /** Origin of limits declared by an administrator. */
  private static final String MANUAL = "MANUAL";
  /** Origin of limits published by the provider catalog. */
  private static final String PROVIDER = "PROVIDER";
  /** Smallest window the capability reader accepts as certified. */
  private static final long MIN_CERTIFIED_WINDOW = 1024L;

  /** Derives the limit certification from the stored capabilities, so both optional
   * fields always agree with them whatever the caller passes. */
  public DeploymentResponse {
    limitsCertified = certified(capabilities);
    limitsSource = source(capabilities);
  }

  private static boolean certified(Map<String, String> capabilities) {
    if (capabilities == null || capabilities.get("context_window_tokens") == null) {
      return false;
    }
    try {
      return Double.parseDouble(capabilities.get("context_window_tokens")) >= MIN_CERTIFIED_WINDOW;
    } catch (NumberFormatException exception) {
      return false;
    }
  }

  private static String source(Map<String, String> capabilities) {
    if (!certified(capabilities)) {
      return null;
    }
    return MANUAL.equals(capabilities.get("source")) ? MANUAL : PROVIDER;
  }
}
