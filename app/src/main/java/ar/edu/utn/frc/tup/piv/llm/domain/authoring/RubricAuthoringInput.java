package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;

/** Pedido del modo A que viaja en la cola: validación previa o propuesta.
 * @param userPrompt user prompt aceptado, sin etiquetas nuestras
 * @param dimensions dimensiones ya validadas
 * @param caseCount casos de golden set a proponer, de 3 a 5 */
public record RubricAuthoringInput(String userPrompt, List<DimensionDraft> dimensions, int caseCount) {

  /** Copia las dimensiones. */
  public RubricAuthoringInput {
    dimensions = List.copyOf(dimensions);
  }

  /** @return las claves, en orden */
  public List<String> keys() {
    return dimensions.stream().map(DimensionDraft::key).toList();
  }
}
