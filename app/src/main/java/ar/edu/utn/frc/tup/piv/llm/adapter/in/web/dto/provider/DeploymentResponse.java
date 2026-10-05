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
    Map<String, String> capabilities) { }
