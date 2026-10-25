package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DraftWarning;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PromptDraftResult;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;

/** Estado de un pedido de prompt detallado; el resultado aparece al completarse.
 * @param id identificador del pedido
 * @param state QUEUED, RUNNING, COMPLETED o FAILED
 * @param result prompt propuesto, o {@code null}
 * @param error código del fallo, o {@code null} */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EvaluationPromptDraftResponse(UUID id, String state, Draft result, String error) {

  /** @param job trabajo guardado
   * @param mapper lector del resultado
   * @return la respuesta del pedido */
  public static EvaluationPromptDraftResponse from(AuthoringJob job, ObjectMapper mapper) {
    Draft draft = job.payload().result() == null ? null : Draft.from(read(job.payload().result(), mapper));
    return new EvaluationPromptDraftResponse(job.id(), job.status().name(), draft, job.payload().failureCode());
  }

  private static PromptDraftResult read(String json, ObjectMapper mapper) {
    try {
      return mapper.readValue(json, PromptDraftResult.class);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("El resultado guardado es ilegible", e);
    }
  }

  /** @param detailedPrompt prompt detallado propuesto
   * @param warnings advertencias para el docente
   * @param generatorVersion versión de la plantilla
   * @param modelId modelo que lo generó */
  public record Draft(
      @JsonProperty("detailed_prompt") String detailedPrompt,
      List<Warning> warnings,
      @JsonProperty("generator_version") String generatorVersion,
      @JsonProperty("model_id") String modelId) {

    static Draft from(PromptDraftResult result) {
      return new Draft(result.detailedPrompt(), result.warnings().stream().map(Warning::from).toList(),
          result.generatorVersion(), result.modelId());
    }
  }

  /** @param type tipo de advertencia
   * @param message explicación breve */
  public record Warning(String type, String message) {
    static Warning from(DraftWarning warning) {
      return new Warning(warning.type(), warning.message());
    }
  }
}
