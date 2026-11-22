package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricRules;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricRejectedException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DimensionDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Cuerpos HTTP del armado simplificado de rúbrica (curso). Snake_case en el
 * cable; nunca exponen ids internos, revisiones ni el system prompt. */
public final class RubricAuthoringDtos {

  private RubricAuthoringDtos() {
  }

  /** @param dimensions dimensiones del pedido
   * @return las dimensiones validadas (1..10, pesos que suman 100)
   * @throws CodedException 422 si alguna no cumple */
  public static List<DimensionDraft> drafts(List<DimensionRequest> dimensions) {
    try {
      if (dimensions == null || dimensions.stream().anyMatch(Objects::isNull)) {
        throw new IllegalArgumentException("dimensions are required");
      }
      return DimensionDraft.validated(dimensions.stream().map(DimensionRequest::toDomain).toList());
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable(invalid);
    } catch (RubricRejectedException rejected) {
      throw RubricRules.coded(rejected);
    }
  }

  /** @param invalid bundle rechazado
   * @return 422 con un error por ruta */
  public static CodedException coded(InvalidRubricBundleException invalid) {
    List<Map<String, Object>> errors = invalid.violations().stream()
        .map(v -> CatalogCodes.fieldError(v.path(), v.code(), fieldParams(v))).toList();
    return LlmErrorCode.from(invalid.code()).orElse(LlmErrorCode.RUBRIC_BUNDLE_INVALID)
        .exception(invalid.getMessage(), Map.of(), errors);
  }

  // El mensaje y los parámetros del error, si los trae.
  private static Map<String, Object> fieldParams(BundleViolation violation) {
    Map<String, Object> params = new java.util.LinkedHashMap<>();
    if (violation.params() != null) {
      params.putAll(violation.params());
    }
    params.put("message", violation.message());
    return params;
  }

  /** @param key clave estable, en minúscula
   * @param name nombre visible
   * @param weight peso; las dimensiones suman 100
   * @param description qué evalúa */
  public record DimensionRequest(String key, String name, BigDecimal weight, String description) {

    DimensionDraft toDomain() {
      return new DimensionDraft(key, name, weight, description);
    }
  }

  /** @param dimensions dimensiones
   * @param caseCount casos de golden set, de 3 a 12 (por defecto, el configurado) */
  public record PromptPreviewRequest(List<DimensionRequest> dimensions,
      @JsonProperty("case_count") Integer caseCount) { }

  /** @param userPrompt texto para aceptar, editar o rechazar
   * @param templateVersion versión de la plantilla
   * @param caseCount casos pedidos */
  public record PromptPreviewResponse(@JsonProperty("user_prompt") String userPrompt,
      @JsonProperty("template_version") String templateVersion,
      @JsonProperty("case_count") int caseCount) { }

  /** @param dimensions dimensiones
   * @param userPrompt user prompt aceptado
   * @param caseCount casos de golden set, de 3 a 12 */
  public record ExternalTemplateRequest(List<DimensionRequest> dimensions,
      @JsonProperty("user_prompt") String userPrompt,
      @JsonProperty("case_count") Integer caseCount) { }

  /** @param schemaVersion versión del esquema
   * @param instructionsText texto para la IA externa
   * @param jsonTemplate plantilla reducida a completar */
  public record ExternalTemplateResponse(@JsonProperty("schema_version") int schemaVersion,
      @JsonProperty("instructions_text") String instructionsText,
      @JsonProperty("json_template") JsonNode jsonTemplate) { }

  /** @param dimensions dimensiones del pedido: nombre, peso y descripción
   * @param pastedText lo que devolvió la IA externa */
  public record ExternalValidationRequest(List<DimensionRequest> dimensions,
      @JsonProperty("pasted_text") String pastedText) { }

  /** @param valid si cumple todas las reglas
   * @param errors errores con su ruta
   * @param bundle bundle normalizado, o {@code null} */
  public record ExternalValidationResponse(boolean valid, List<ErrorItem> errors, JsonNode bundle) { }

  /** @param path ruta exacta del campo
   * @param code código estable
   * @param message detalle */
  public record ErrorItem(String path, String code, String message) {

    /** @param violation error del bundle
     * @return el error para el cable */
    public static ErrorItem from(BundleViolation violation) {
      return new ErrorItem(violation.path(), violation.code(), violation.message());
    }
  }

  /** @param origin origen del bundle
   * @param rubricName nombre; optativo con base
   * @param userPrompt prompt aceptado
   * @param bundle bundle revisado
   * @param baseRubricVersionId versión base
   * @param deploymentId modelo; optativo */
  public record ConfirmationRequest(String origin, @JsonProperty("rubric_name") String rubricName,
      @JsonProperty("user_prompt") String userPrompt, JsonNode bundle,
      @JsonProperty("base_rubric_version_id") UUID baseRubricVersionId,
      @JsonProperty("deployment_id") UUID deploymentId) { }

  /** Cuerpo de los casos de prueba nuevos de un pack.
   * @param origin MANUAL, AI_ASSISTED o EXTERNAL_AI
   * @param name nombre de los casos de prueba
   * @param goldenCases casos, con la forma de los del bundle
   * @param deploymentId modelo candidato con el que calibrar; optativo */
  public record GoldenSetConfirmationRequest(String origin, String name,
      @JsonProperty("golden_cases") JsonNode goldenCases,
      @JsonProperty("deployment_id") UUID deploymentId) { }

  /** Respuesta de los casos de prueba nuevos.
   * @param goldenSetVersionId golden set publicado
   * @param calibrationRunId corrida de calibración encolada
   * @param state estado de la corrida
   * @param links rutas para seguir la corrida */
  public record GoldenSetConfirmationResponse(@JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
      @JsonProperty("calibration_run_id") UUID calibrationRunId,
      String state, Map<String, String> links) { }

  /** @param rubricVersionId rúbrica publicada
   * @param goldenSetVersionId golden set publicado
   * @param calibrationRunId corrida de calibración encolada
   * @param state estado de la corrida
   * @param links rutas para seguir la corrida */
  public record ConfirmationResponse(@JsonProperty("rubric_version_id") UUID rubricVersionId,
      @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
      @JsonProperty("calibration_run_id") UUID calibrationRunId,
      String state, Map<String, String> links) { }
}
