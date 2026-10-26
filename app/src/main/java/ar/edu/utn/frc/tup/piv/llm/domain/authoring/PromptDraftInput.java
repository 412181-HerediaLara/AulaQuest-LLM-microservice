package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;

/** Lo que el docente manda para armar el prompt detallado del evaluador.
 * Se valida antes de llamar al modelo: un pedido inválido no gasta.
 * @param teacherPrompt qué evaluar y cómo, en palabras del docente
 * @param dimensions rúbrica 1..N con pesos que suman 100 */
public record PromptDraftInput(String teacherPrompt, List<RubricDimensionSpec> dimensions) {
  /** Largo máximo del prompt del docente. */
  public static final int MAX_TEACHER_PROMPT = 4000;

  /** Exige prompt, de 1 a 10 dimensiones y pesos válidos que sumen 100. */
  public PromptDraftInput {
    AuthoringText.require(teacherPrompt, "teacher_prompt", MAX_TEACHER_PROMPT);
    dimensions = RubricSpecs.validated(dimensions);
  }

  /** @return las claves de las dimensiones, en orden */
  public List<String> keys() {
    return dimensions.stream().map(RubricDimensionSpec::key).toList();
  }
}
