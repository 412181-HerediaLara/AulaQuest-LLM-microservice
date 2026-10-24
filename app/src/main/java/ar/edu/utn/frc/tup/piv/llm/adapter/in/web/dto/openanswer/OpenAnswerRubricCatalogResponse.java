package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.openanswer;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.PredefinedRubric;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

// Catálogo de rúbricas predefinidas en snake_case. El front copia
// grading_instructions y { id, version } al criterion de Tema 04.
/** @param rubrics rúbricas vigentes, en el orden en que se muestran */
public record OpenAnswerRubricCatalogResponse(
    @JsonProperty("rubrics") List<Rubric> rubrics) {

  /** @param catalog catálogo del dominio
   * @return la respuesta HTTP */
  public static OpenAnswerRubricCatalogResponse from(List<PredefinedRubric> catalog) {
    return new OpenAnswerRubricCatalogResponse(catalog.stream().map(Rubric::from).toList());
  }

  /** @param id identificador estable, el de rubric_ref
   * @param version versión vigente del texto
   * @param title nombre que ve el docente
   * @param description cuándo conviene usarla
   * @param gradingInstructions texto que se copia a la pregunta
   * @param isDefault si es la que se usa cuando la pregunta no trae rúbrica */
  public record Rubric(
      @JsonProperty("id") String id,
      @JsonProperty("version") int version,
      @JsonProperty("title") String title,
      @JsonProperty("description") String description,
      @JsonProperty("grading_instructions") String gradingInstructions,
      @JsonProperty("default") boolean isDefault) {

    static Rubric from(PredefinedRubric rubric) {
      return new Rubric(rubric.id(), rubric.version(), rubric.title(), rubric.description(),
          rubric.gradingInstructions(), rubric.isDefault());
    }
  }
}
