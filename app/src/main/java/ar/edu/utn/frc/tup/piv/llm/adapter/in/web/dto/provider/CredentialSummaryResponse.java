package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

// DTO de frontera HTTP para CredentialSummary; componentes en snake_case.
public record CredentialSummaryResponse(
    UUID id,
    @JsonProperty("provider_key") String providerKey,
    @JsonProperty("display_name") String displayName,
    Map<String, String> configuration,
    String mask,
    String state,
    @JsonProperty("created_at") Instant createdAt) { }
