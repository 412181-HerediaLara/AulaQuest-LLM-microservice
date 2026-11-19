package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationBundleDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.InstitutionalBundleDraftService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;
import java.util.List;
import java.util.UUID;

/** Cables de la validación y la creación de borradores desde un bundle. */
public interface CalibrationBundleDtos {

  /**
   * Error o aviso con la ruta JSON pointer que lo causa.
   *
   * @param path ruta del campo, por ejemplo {@code /dimensions/0/weight}
   * @param message texto del problema
   * @param code código estable del problema
   * @param params parámetros estructurados, o nulo
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Issue(String path, String message, String code, Map<String, Object> params) {

    /**
     * @param violation error o aviso del bundle
     * @return el mismo problema para el cable
     */
    public static Issue from(BundleViolation violation) {
      return new Issue(violation.path(), violation.message(), violation.code(),
          violation.params());
    }
  }

  /**
   * Resultado de validar: 200 aunque el bundle sea inválido.
   *
   * @param valid {@code true} si el bundle se puede crear
   * @param errors errores con su ruta
   * @param warnings avisos con su ruta
   */
  public record ValidationResponse(boolean valid, List<Issue> errors, List<Issue> warnings) {

    /**
     * @param validation resultado del validador
     * @return la respuesta para el cable
     */
    public static ValidationResponse from(BundleValidation validation) {
      return new ValidationResponse(validation.valid(),
          validation.errors().stream().map(Issue::from).toList(),
          validation.warnings().stream().map(Issue::from).toList());
    }
  }

  /**
   * Lo que el admin creó: plantilla institucional y golden set de
   * plataforma, ambos en borrador.
   *
   * @param rubricTemplateId plantilla institucional en borrador
   * @param goldenSetId golden set de plataforma en borrador
   * @param warnings avisos del bundle
   */
  public record AdminCreatedResponse(@JsonProperty("rubric_template_id") UUID rubricTemplateId,
      @JsonProperty("golden_set_id") UUID goldenSetId, List<Issue> warnings) {

    /**
     * @param created resultado del servicio admin
     * @return la respuesta para el cable
     */
    public static AdminCreatedResponse from(InstitutionalBundleDraftService.Created created) {
      return new AdminCreatedResponse(created.rubricTemplateId(), created.goldenSetId(),
          created.warnings().stream().map(Issue::from).toList());
    }
  }

  /** @param draftId borrador
   * @param rubricVersionId rúbrica
   * @param goldenSetVersionId golden set
   * @param skillVersionIds skills
   * @param warnings avisos
   * @param challengeId desafío, o nulo */
  public record CreatedResponse(@JsonProperty("draft_id") UUID draftId,
      @JsonProperty("rubric_version_id") UUID rubricVersionId,
      @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
      @JsonProperty("skill_version_ids") List<UUID> skillVersionIds,
      List<Issue> warnings,
      @JsonProperty("challenge_id") @JsonInclude(JsonInclude.Include.NON_NULL) UUID challengeId) {

    /**
     * @param created resultado del servicio
     * @return la respuesta para el cable
     */
    public static CreatedResponse from(CalibrationBundleDraftService.Created created) {
      return new CreatedResponse(created.draftId(), created.rubricVersionId(), created.goldenSetVersionId(),
          created.skillVersionIds(), created.warnings().stream().map(Issue::from).toList(),
          created.challengeId());
    }
  }
}
