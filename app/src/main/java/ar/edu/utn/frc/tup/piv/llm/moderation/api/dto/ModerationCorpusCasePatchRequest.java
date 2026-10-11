package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Edición de un caso (PATCH): solo cambian los campos enviados.
 * @param candidate mensaje nuevo, de 1 a 4096 caracteres
 * @param context contexto nuevo
 * @param label etiquetado nuevo, al mismo nivel en el JSON
 * @param reason motivo de la edición */
public record ModerationCorpusCasePatchRequest(
    @Pattern(regexp = ".*\\S.*", message = "candidate must not be blank")
        @Size(max = ModerationCorpusCaseRequest.MAX_CANDIDATE,
            message = "candidate must be at most 4096 characters")
        @JsonProperty("candidate")
        String candidate,
    @Size(max = ModerationCorpusCaseRequest.MAX_CONTEXT,
            message = "context must have at most 3 messages")
        @Valid
        @JsonProperty("context")
        List<ContextMessageRequest> context,
    @JsonUnwrapped @Valid LabelingPatch label,
    @NotBlank(message = "reason is required")
        @Size(max = ModerationCorpusCaseRequest.MAX_REASON,
            message = "reason must be at most 500 characters")
        @JsonProperty("reason")
        String reason) {

  /** Campos del etiquetado que se quieren cambiar.
   * @param category categoría nueva
   * @param expectedSeverity LOW, MEDIUM o HIGH
   * @param expectedBlock bloqueo nuevo
   * @param doubtful dudoso nuevo
   * @param notes notas nuevas */
  public record LabelingPatch(
      @JsonProperty("category") String category,
      @Pattern(regexp = "LOW|MEDIUM|HIGH",
              message = "expected_severity must be LOW, MEDIUM or HIGH")
          @JsonProperty("expected_severity")
          String expectedSeverity,
      @JsonProperty("expected_block") Boolean expectedBlock,
      @JsonProperty("doubtful") Boolean doubtful,
      @JsonProperty("notes") String notes) {
  }
}
