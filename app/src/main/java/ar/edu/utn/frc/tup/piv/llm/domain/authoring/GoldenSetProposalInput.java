package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;
import java.util.UUID;

/** @param teacherPrompt prompt del docente para el golden set asistido, opcional
 * @param challengeStatement enunciado del desafío, sin la solución
 * @param externalChallengeId identificador del desafío, opcional
 * @param dimensions rúbrica 1..N con pesos que suman 100
 * @param count cuántos casos proponer, de 1 a 12
 * @param rubricVersionId rúbrica de origen, o {@code null} */
public record GoldenSetProposalInput(String teacherPrompt, String challengeStatement, String externalChallengeId,
    List<RubricDimensionSpec> dimensions, int count, UUID rubricVersionId) {
  /** Casos máximos: los mismos que admite una versión de golden set. */
  public static final int MAX_CASES = 12;
  /** Casos que se proponen cuando el pedido no indica cuántos. */
  public static final int DEFAULT_CASES = 6;
  /** Largo máximo de los textos del docente. */
  private static final int MAX_TEXT = 4000;
  /** Largo máximo del identificador del desafío. */
  private static final int MAX_ID = 120;

  /** Sin rúbrica de origen.
   * @param teacherPromptParam prompt del docente
   * @param challengeStatementParam enunciado
   * @param externalChallengeIdParam desafío
   * @param dimensionsParam rúbrica
   * @param countParam casos */
  public GoldenSetProposalInput(String teacherPromptParam, String challengeStatementParam,
      String externalChallengeIdParam, List<RubricDimensionSpec> dimensionsParam, int countParam) {
    this(teacherPromptParam, challengeStatementParam, externalChallengeIdParam, dimensionsParam, countParam, null);
  }

  /** Exige enunciado, rúbrica válida y de 1 a 12 casos. */
  public GoldenSetProposalInput {
    AuthoringText.optional(teacherPrompt, "teacher_prompt", MAX_TEXT);
    AuthoringText.require(challengeStatement, "challenge_context.statement", MAX_TEXT);
    AuthoringText.optional(externalChallengeId, "challenge_context.external_challenge_id", MAX_ID);
    dimensions = RubricSpecs.validated(dimensions);
    if (count < 1 || count > MAX_CASES) {
      throw new IllegalArgumentException("count must be between 1 and 12");
    }
  }

  /** @return las claves de las dimensiones, en orden */
  public List<String> keys() {
    return dimensions.stream().map(RubricDimensionSpec::key).toList();
  }
}
