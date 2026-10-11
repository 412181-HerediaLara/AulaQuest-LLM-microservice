package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;
import java.util.UUID;

/** @param id identificador del caso
 * @param caseRef referencia legible: c-001, g-001...
 * @param dataset CALIBRATION o GOLDEN
 * @param candidate mensaje a clasificar
 * @param context mensajes de contexto
 * @param label categoría, severidad (LOW/MEDIUM/HIGH) y notas */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModerationCorpusCaseResponse(
    @JsonProperty("id") UUID id,
    @JsonProperty("case_ref") String caseRef,
    @JsonProperty("dataset") String dataset,
    @JsonProperty("candidate") String candidate,
    @JsonProperty("context") List<ContextMessageRequest> context,
    @JsonUnwrapped LabelView label) {

  /** @param category categoría del corpus
   * @param expectedSeverity LOW, MEDIUM o HIGH
   * @param expectedBlock si debe bloquearse
   * @param doubtful si el etiquetado es dudoso
   * @param notes notas del etiquetador
   * @param secondAnnotation etiqueta del segundo anotador, solo lectura */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record LabelView(
      @JsonProperty("category") String category,
      @JsonProperty("expected_severity") String expectedSeverity,
      @JsonProperty("expected_block") boolean expectedBlock,
      @JsonProperty("doubtful") boolean doubtful,
      @JsonProperty("notes") String notes,
      @JsonProperty("second_annotation") String secondAnnotation) {
  }
}
