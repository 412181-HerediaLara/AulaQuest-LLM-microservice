package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** @param identity número, hash, golden pareado y versión padre
 * @param corpusPolicy severidad (LOW, MEDIUM, HIGH) por categoría del corpus
 * @param thresholds umbrales por proveedor
 * @param providerCategories severidad por categoría del proveedor, por proveedor
 * @param categoryMap categoría del corpus a categoría del proveedor
 * @param origin quién la guardó, cuándo y por qué */
public record ModerationPolicyVersionResponse(
    @JsonUnwrapped Identity identity,
    @JsonProperty("corpus_policy") Map<String, String> corpusPolicy,
    @JsonProperty("thresholds") Map<String, ModerationPolicyVersionRequest.Threshold> thresholds,
    @JsonProperty("provider_categories") Map<String, Map<String, String>> providerCategories,
    @JsonProperty("category_map") Map<String, String> categoryMap,
    @JsonUnwrapped Origin origin) {

  /** @param version número de versión
   * @param policyHash SHA-256 del mapa del corpus
   * @param goldenVersion versión del golden pareada
   * @param parentVersion versión anterior, nula en la primera */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Identity(
      @JsonProperty("version") int version,
      @JsonProperty("policy_hash") String policyHash,
      @JsonProperty("golden_version") int goldenVersion,
      @JsonProperty("parent_version") Integer parentVersion) {
  }

  /** @param reason motivo del alta
   * @param actor ADMIN que la guardó
   * @param createdAt cuándo se guardó */
  public record Origin(
      @JsonProperty("reason") String reason,
      @JsonProperty("actor") UUID actor,
      @JsonProperty("created_at") Instant createdAt) {
  }
}
