package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.UUID;

/** Pedido del modo A que viaja en la cola: validación previa o propuesta.
 * @param userPrompt user prompt aceptado, sin etiquetas nuestras
 * @param dimensions dimensiones ya validadas
 * @param caseCount casos de golden set a proponer, de 3 a 5
 * @param deploymentId modelo elegido para generar, o {@code null} para el del generador */
public record RubricAuthoringInput(String userPrompt, List<DimensionDraft> dimensions, int caseCount,
    @JsonInclude(JsonInclude.Include.NON_NULL) UUID deploymentId) {

  /** Copia las dimensiones. */
  public RubricAuthoringInput {
    dimensions = List.copyOf(dimensions);
  }

  /** Pedido sin modelo elegido: rige el del generador.
   * @param userPromptParam user prompt aceptado
   * @param dimensionsParam dimensiones ya validadas
   * @param caseCountParam casos de golden set a proponer */
  public RubricAuthoringInput(String userPromptParam, List<DimensionDraft> dimensionsParam, int caseCountParam) {
    this(userPromptParam, dimensionsParam, caseCountParam, null);
  }

  /** @return las claves, en orden */
  public List<String> keys() {
    return dimensions.stream().map(DimensionDraft::key).toList();
  }
}
