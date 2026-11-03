package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ProfileHash;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Puntúa un caso propuesto con el evaluador del curso, por el mismo camino y
 * con el mismo contrato que la calibración, para que la nota sugerida sea la
 * que el modelo pondría. El docente puede corregirla después. */
@Component
@DetailedPromptEnabled
public class ProposedCaseScorer {
  /** Espera máxima por caso. */
  private static final Duration TIMEOUT = Duration.ofSeconds(60);
  /** Capacidad inicial del texto de la rúbrica. */
  private static final int RUBRIC_INITIAL_CAPACITY = 700;

  /** Invocación del evaluador por el AI Gateway. */
  private final ModelInvocationService models;
  /** Serializa anclas, contexto y conversación. */
  private final ObjectMapper mapper;
  /** Prompts y parser de la calibración. */
  private final CalibrationEvaluationPrompts prompts;

  /** @param modelsParam invocación del evaluador
   * @param mapperParam serializador JSON */
  public ProposedCaseScorer(ModelInvocationService modelsParam, ObjectMapper mapperParam) {
    this.models = modelsParam;
    this.mapper = mapperParam;
    this.prompts = new CalibrationEvaluationPrompts(mapperParam);
  }

  /** @param dimensions rúbrica 1..N del docente
   * @param challengeStatement enunciado del desafío
   * @param transcript conversación a puntuar
   * @param teacherPrompt instrucciones del docente para evaluar
   * @return nota entera de 0 a 100 por clave de la rúbrica
   * @throws InvalidAuthoringOutputException si la respuesta es inválida */
  public Map<String, Integer> score(
      List<RubricDimensionSpec> dimensions, String challengeStatement,
      List<ProposedGoldenCase.Turn> transcript, String teacherPrompt) {
    List<String> keys = dimensions.stream().map(RubricDimensionSpec::key).toList();
    String rubric = rubricText(dimensions);
    String profileHash = ProfileHash.sha256(rubric);
    var context = mapper.createObjectNode().put("statement", challengeStatement);
    // Como la corrida de curso: el modelo no repite el hash (qwen lo copiaba
    // truncado) y la respuesta se valida acá contra el hash del servidor.
    var result = models.invokeEvaluator(ModelFunction.EVALUATOR,
        prompts.courseInstructions(rubric, teacherPrompt),
        EvaluatorPrompt.userPrompt(context, mapper.valueToTree(transcript)), TIMEOUT,
        new ModelInvocationService.EvaluatorInvocationOptions(null, null, false));
    if (result == null) {
      throw new IllegalStateException("El AI Gateway devolvió un resultado vacío");
    }
    try {
      return prompts.parseScoresModularWithServerHash(result.text(), keys, profileHash);
    } catch (IllegalArgumentException invalid) {
      throw new InvalidAuthoringOutputException(
          "evaluator scores do not match the rubric: " + invalid.getMessage(), invalid);
    }
  }

  // Mismo formato que la calibración: clave (nombre, peso): criterio Anclas: ...
  private String rubricText(List<RubricDimensionSpec> dimensions) {
    StringBuilder rubric = new StringBuilder(RUBRIC_INITIAL_CAPACITY);
    for (RubricDimensionSpec dimension : dimensions) {
      rubric.append(dimension.key()).append(" (").append(dimension.name()).append(", peso ")
          .append(dimension.weight().toPlainString()).append("): ").append(dimension.description())
          .append(" Anclas: ").append(json(dimension.anchors())).append('\n');
    }
    return rubric.toString();
  }

  private String json(Object value) {
    try {
      return mapper.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudieron serializar las anclas", e);
    }
  }
}
