package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Alta de un caso (POST /admin/moderation/corpus/cases).
 * @param candidate mensaje a clasificar, de 1 a 4096 caracteres
 * @param context hasta tres mensajes de contexto
 * @param label categoría, severidad y notas, al mismo nivel en el JSON
 * @param reason motivo del alta */
public record ModerationCorpusCaseRequest(
    @NotBlank(message = "candidate is required")
        @Size(max = ModerationCorpusCaseRequest.MAX_CANDIDATE,
            message = "candidate must be at most 4096 characters")
        @JsonProperty("candidate")
        String candidate,
    @Size(max = ModerationCorpusCaseRequest.MAX_CONTEXT,
            message = "context must have at most 3 messages")
        @Valid
        @JsonProperty("context")
        List<ContextMessageRequest> context,
    @JsonUnwrapped @NotNull @Valid Labeling label,
    @NotBlank(message = "reason is required")
        @Size(max = ModerationCorpusCaseRequest.MAX_REASON,
            message = "reason must be at most 500 characters")
        @JsonProperty("reason")
        String reason) {

  /** Longitud máxima del mensaje candidato. */
  static final int MAX_CANDIDATE = 4096;
  /** Cantidad máxima de mensajes de contexto. */
  static final int MAX_CONTEXT = 3;
  /** Longitud máxima del motivo. */
  static final int MAX_REASON = 500;

  /** Etiquetado del caso, tal como viaja en el JSON.
   * @param category categoría del corpus
   * @param expectedSeverity LOW, MEDIUM o HIGH
   * @param expectedBlock si debe bloquearse
   * @param doubtful si el etiquetado es dudoso
   * @param notes notas del etiquetador */
  public record Labeling(
      @NotBlank(message = "category is required")
          @JsonProperty("category")
          String category,
      @NotNull(message = "expected_severity is required")
          @Pattern(regexp = "LOW|MEDIUM|HIGH",
              message = "expected_severity must be LOW, MEDIUM or HIGH")
          @JsonProperty("expected_severity")
          String expectedSeverity,
      @NotNull(message = "expected_block is required")
          @JsonProperty("expected_block")
          Boolean expectedBlock,
      @JsonProperty("doubtful") Boolean doubtful,
      @JsonProperty("notes") String notes) {
  }
}
