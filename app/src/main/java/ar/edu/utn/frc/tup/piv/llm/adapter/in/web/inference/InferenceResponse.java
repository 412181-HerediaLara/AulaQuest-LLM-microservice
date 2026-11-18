package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.inference;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

// Recibo de la operación. Usa `//` y no Javadoc: PMD topa el Javadoc.
//  - identity: versión, id, hash y estado.
//  - waitingReason: motivo de espera, solo con WAITING.
//  - aiHoldUntil: fin de la retención de política, solo con WAITING.
//  - failure: fallo, solo con FAILED.
//  - output: salida original, o null.
//  - run: modelo, uso, gasto, fin de la generación y con qué key se corrigió.
//  - timeline: fechas de la operación.
public record InferenceResponse(@JsonUnwrapped Identity identity,
    @JsonProperty("waiting_reason") String waitingReason, @JsonProperty("ai_hold_until") Instant aiHoldUntil,
    Failure failure, Output output,
    @JsonUnwrapped Run run, @JsonUnwrapped Timeline timeline) {

  /** @param contractVersion versión del contrato
   * @param inferenceId id de la operación
   * @param requestSha256 hash del cuerpo
   * @param status estado de ejecución */
  public record Identity(@JsonProperty("contract_version") int contractVersion,
      @JsonProperty("inference_id") String inferenceId, @JsonProperty("request_sha256") String requestSha256,
      String status) { }

  /** @param reason motivo estable
   * @param detail detalle sin contenido */
  public record Failure(String reason, String detail) { }

  /** @param rawText texto exacto del modelo
   * @param parsed objeto interpretado, o {@code null} si no valida
   * @param schemaValid si cumple el esquema
   * @param schemaErrors errores por JSON Pointer */
  public record Output(@JsonProperty("raw_text") String rawText,
      @JsonInclude(JsonInclude.Include.ALWAYS) JsonNode parsed,
      @JsonProperty("schema_valid") boolean schemaValid,
      @JsonProperty("schema_errors") @JsonInclude(JsonInclude.Include.ALWAYS) List<SchemaError> schemaErrors) { }

  /** @param path JSON Pointer
   * @param message qué no cumple */
  public record SchemaError(String path, String message) { }

  /** @param model modelo, o {@code null}
   * @param usage tokens, o {@code null}
   * @param cost gasto
   * @param finishReason fin de la generación, o {@code null}
   * @param credential con qué key se corrigió, o {@code null} si no se sabe
   *     (recibos viejos) */
  public record Run(Model model, Usage usage, Cost cost, @JsonProperty("finish_reason") String finishReason,
      @JsonProperty("credential") @JsonInclude(JsonInclude.Include.NON_NULL) CredentialUse credential) {
    /** Run without credential information.
     * @param modelParam model, or {@code null}
     * @param usageParam tokens, or {@code null}
     * @param costParam spend
     * @param finishReasonParam end of the generation, or {@code null} */
    public Run(Model modelParam, Usage usageParam, Cost costParam, String finishReasonParam) {
      this(modelParam, usageParam, costParam, finishReasonParam, null);
    }
  }

  /** @param scope PERSONAL (the teacher key) or ORGANIZATION (the organization key)
   * @param fallbackReason why the organization graded instead of the teacher
   *     key, only with ORGANIZATION */
  public record CredentialUse(@JsonProperty("scope") String scope,
      @JsonProperty("fallback_reason") @JsonInclude(JsonInclude.Include.NON_NULL) String fallbackReason) { }

  /** @param provider proveedor
   * @param modelId modelo
   * @param configurationVersion versión de la configuración */
  public record Model(String provider, @JsonProperty("model_id") String modelId,
      @JsonProperty("configuration_version") String configurationVersion) { }

  /** @param inputTokens tokens de entrada
   * @param outputTokens tokens de salida
   * @param measurement PROVIDER_REPORTED o ESTIMATED */
  public record Usage(@JsonProperty("input_tokens") int inputTokens,
      @JsonProperty("output_tokens") int outputTokens, String measurement) { }

  /** @param state NOT_CHARGED, CHARGED o UNCERTAIN
   * @param estimatedUsd costo en USD, o {@code null}
   * @param measurement PROVIDER_REPORTED o ESTIMATED */
  public record Cost(String state,
      @JsonProperty("estimated_usd") @JsonInclude(JsonInclude.Include.ALWAYS) BigDecimal estimatedUsd,
      String measurement) { }

  /** @param createdAt aceptación
   * @param dispatchedAt despacho, o {@code null}
   * @param completedAt estado terminal, o {@code null}
   * @param outputPurgedAt purga de la salida, o {@code null} */
  public record Timeline(@JsonProperty("created_at") Instant createdAt,
      @JsonProperty("dispatched_at") Instant dispatchedAt, @JsonProperty("completed_at") Instant completedAt,
      @JsonProperty("output_purged_at") Instant outputPurgedAt) { }
}
