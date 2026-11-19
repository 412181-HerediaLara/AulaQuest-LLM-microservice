package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.JsonObjectExtractor;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationTeamParser;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamEvaluation;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TurnCitation;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Prompt y lectura de los evaluadores A y B: misma rúbrica, mismas skills
 * y mismo formato (nivel, puntaje y cita del alumno por dimensión). */
public final class EvaluationTeamPrompt {
  /** Apertura del prompt de sistema del equipo. */
  static final String OPENING =
      "Eres un evaluador que puntúa una transcripción de tutoría según las dimensiones de esta rúbrica."
          + " Para cada dimensión elegís el nivel que mejor describe lo que hizo el alumno (low, medium o"
          + " high, según las anclas), un puntaje entero de 0 a 100 y el turno del alumno que justifica"
          + " tu elección.\n\n";

  /** Formato de la respuesta, con la lista de claves al final. */
  private static final String FORMAT =
      "\nRespondé únicamente un JSON, sin Markdown ni texto alrededor, con esta forma:\n"
          + "{\"schemaVersion\":\"" + EvaluationTeamParser.SCHEMA_VERSION + "\",\"dimensions\":["
          + "{\"unitId\":\"<clave>\",\"level\":\"low|medium|high\",\"score\":<entero 0-100>,"
          + "\"citation\":{\"turn\":<índice>,\"text\":\"<cita textual corta>\"}}]}\n"
          + "Reglas del formato:\n"
          + "- Un objeto por dimensión, con exactamente estas claves de unitId, sin repetir ni omitir: %s.\n"
          + "- citation.turn es el índice (desde 0) del turno del alumno dentro de la transcripción;"
          + " citation.text es un fragmento textual de ese turno de hasta %d caracteres.\n"
          + "- Toda dimensión necesita su cita: sin cita, el nivel no es válido. Citá solo turnos del alumno"
          + " que existan; no inventes ni parafrasees.\n"
          + "- El nivel y el puntaje tienen que ser coherentes con las anclas de la dimensión.\n"
          + "- No incluyas razonamiento ni otros campos.\n";

  private EvaluationTeamPrompt() { }

  /** @param dimensions dimensiones efectivas de la rúbrica
   * @return el prompt de sistema del equipo y los pesos por dimensión, sin skills */
  public static EvaluatorPrompt.Rendered render(List<EffectiveDimension> dimensions) {
    return render(dimensions, "", "");
  }

  /** @param dimensions dimensiones efectivas de la rúbrica
   * @param skillSection skills del curso, delimitadas; vacío si no hay
   * @param teacherSection instrucciones del docente; vacío si no hay
   * @return el prompt de sistema del equipo y los pesos */
  public static EvaluatorPrompt.Rendered render(
      List<EffectiveDimension> dimensions, String skillSection, String teacherSection) {
    return render(dimensions, skillSection, teacherSection, "");
  }

  /** @param dimensions dimensiones efectivas de la rúbrica
   * @param skillSection skills del curso, delimitadas; vacío si no hay
   * @param teacherSection instrucciones del docente; vacío si no hay
   * @param rulesSection reglas del docente; vacío si no hay
   * @return el prompt de sistema del equipo y los pesos */
  public static EvaluatorPrompt.Rendered render(List<EffectiveDimension> dimensions, String skillSection,
      String teacherSection, String rulesSection) {
    return render(dimensions, skillSection, teacherSection, rulesSection, "");
  }

  /**
   * @param dimensions dimensiones efectivas de la rúbrica
   * @param skillSection skills del curso, delimitadas; vacío si no hay
   * @param teacherSection instrucciones del docente; vacío si no hay
   * @param rulesSection reglas del docente; vacío si no hay
   * @param guideSection guía base: va primero; vacío si no hay
   * @return el prompt de sistema del equipo y los pesos
   */
  public static EvaluatorPrompt.Rendered render(List<EffectiveDimension> dimensions, String skillSection,
      String teacherSection, String rulesSection, String guideSection) {
    Map<String, BigDecimal> weights = new LinkedHashMap<>();
    dimensions.forEach(dimension -> weights.put(dimension.key(), dimension.weight()));
    String keys = String.join(", ", dimensions.stream().map(d -> d.key().toLowerCase(Locale.ROOT)).toList());
    String prompt = OPENING + EvaluatorPrompt.dimensionLines(dimensions)
        + (guideSection == null ? "" : guideSection)
        + (teacherSection == null ? "" : teacherSection)
        + (skillSection == null ? "" : skillSection)
        + (rulesSection == null ? "" : rulesSection)
        + FORMAT.formatted(keys, TurnCitation.MAX_TEXT_LENGTH);
    return new EvaluatorPrompt.Rendered(prompt, weights);
  }

  /** Texto de instrucciones del equipo cuando la rúbrica ya viene armada como
   * texto (la calibración): la misma apertura y el mismo formato con cita.
   * @param rubricText rúbrica tal como la ve el evaluador
   * @param keys claves de las dimensiones, exactamente las que tiene que devolver
   * @param extraSections instrucciones del docente, skills y perfil; vacío si no hay
   * @return las instrucciones del evaluador del equipo */
  public static String instructions(String rubricText, List<String> keys, String extraSections) {
    String lowered = String.join(", ", keys.stream().map(key -> key.toLowerCase(Locale.ROOT)).toList());
    return OPENING + rubricText + "\n" + (extraSections == null ? "" : extraSections)
        + FORMAT.formatted(lowered, TurnCitation.MAX_TEXT_LENGTH);
  }

  /** @param challengeContext contexto del desafío
   * @param transcript transcripción: arreglo de turnos, cuyo índice es el que
   *     cita el evaluador
   * @return prompt de usuario, el mismo del evaluador de siempre
   */
  public static String userPrompt(JsonNode challengeContext, JsonNode transcript) {
    return EvaluatorPrompt.userPrompt(challengeContext, transcript);
  }

  /** @param transcript transcripción enviada al evaluador
   * @return cantidad de turnos, para validar el índice de las citas; -1 si no
   *     es un arreglo
   */
  public static int turnCount(JsonNode transcript) {
    return transcript != null && transcript.isArray() ? transcript.size() : -1;
  }

  /** @param text respuesta cruda del modelo
   * @param rubric prompt renderizado, con las dimensiones de la rúbrica
   * @param turnCount cantidad de turnos enviados, de {@link #turnCount}
   * @return la evaluación validada, un veredicto con cita por dimensión
   * @throws ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException
   *     si no cumple el esquema
   */
  public static TeamEvaluation parse(String text, EvaluatorPrompt.Rendered rubric, int turnCount) {
    List<String> keys = rubric.keys().stream().map(key -> key.toLowerCase(Locale.ROOT)).toList();
    return EvaluationTeamParser.parse(JsonObjectExtractor.extract(text), keys, turnCount);
  }
}
