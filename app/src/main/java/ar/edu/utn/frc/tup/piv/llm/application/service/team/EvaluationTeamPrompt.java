package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.JsonObjectExtractor;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.CitableRuleIds;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationTeamParser;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ScoreBands;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamEvaluation;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TurnCitation;
import com.fasterxml.jackson.databind.JsonNode;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.DimensionVerdict;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Prompt y lectura de los evaluadores A y B: misma rúbrica, mismas skills
 * y mismo formato (nivel, puntaje y cita del alumno por dimensión). */
public final class EvaluationTeamPrompt {
  /** Apertura del prompt de sistema del equipo. */
  static final String OPENING =
      "Aplicá la guía base y las pautas del docente que siguen; citá sus ids en rules.\n"
          + "Eres un evaluador que puntúa una transcripción de tutoría según las dimensiones de esta rúbrica."
          + " Para cada dimensión elegís el nivel que mejor describe lo que hizo el alumno (low, medium o"
          + " high, según las anclas), un puntaje entero de 0 a 100 y el turno del alumno que justifica"
          + " tu elección. El nivel se elige contra las anclas; el puntaje se ubica dentro del rango de ese"
          + " nivel según cuánto y qué tan sostenido es lo que el alumno hizo.\n\n";

  /** Formato de la respuesta, con la lista de claves al final. */
  private static final String FORMAT =
      "\nRespondé únicamente un JSON, sin Markdown ni texto alrededor, con esta forma:\n"
          + "{\"schemaVersion\":\"" + EvaluationTeamParser.SCHEMA_VERSION + "\",\"dimensions\":["
          + "{\"unitId\":\"<clave>\",\"level\":\"low|medium|high\",\"score\":<entero 0-100>,"
          + "\"citation\":{\"turn\":<índice>,\"text\":\"<cita textual corta>\"},"
          + "\"rules\":[\"<id de regla>\"],\"justification\":\"<una frase>\"}]}\n"
          + "Reglas del formato:\n"
          + "- Un objeto por dimensión, con exactamente estas claves de unitId, sin repetir ni omitir: %s.\n"
          + "- citation.turn es el índice (desde 0) del turno dentro de la transcripción, contando TODOS los"
          + " turnos en el orden del arreglo, también los del tutor: el primer turno es el 0. El turno citado tiene"
          + " que ser uno escrito por el alumno, y citation.text es un fragmento textual de ESE turno (no del"
          + " anterior ni del siguiente) de hasta %d caracteres.\n"
          + "- Toda dimensión necesita su cita: sin cita, el nivel no es válido. Citá solo turnos del alumno"
          + " que existan; no inventes ni parafrasees.\n"
          + "- rules lista los ids de las reglas que pesaron en esa dimensión, tal como figuran entre corchetes o"
          + " en negrita en la guía base (P1 a P5, A1 a A6), en las reglas aprobadas del docente (docente:…) y en las"
          + " pautas y skills del docente (D1, D2…, skill-1…); puede ir vacía si ninguna pesó."
          + " Un id que no figure en esas listas se descarta.%s"
          + " justification es una sola frase de hasta " + DimensionVerdict.MAX_JUSTIFICATION + " caracteres.\n"
          + "- Primero elegí el nivel contra las anclas; después ubicá el puntaje DENTRO del rango de ese nivel"
          + " (si la rúbrica trae RANGOS DE PUNTAJE POR NIVEL, esos son los rangos; un puntaje fuera del rango de"
          + " tu nivel se corrige al borde).\n"
          + "- Regla de puntaje, simétrica: el puntaje sale de la evidencia, no de un número de referencia. La nota"
          + " de referencia del ancla es solo el centro típico del rango: no es una nota obligada ni un valor por"
          + " defecto, y no la copies. Dentro del rango de tu nivel, ubicá el puntaje más arriba si además de la"
          + " conducta del ancla muestra rasgos del nivel siguiente o la sostiene en varios turnos, y más abajo si"
          + " la cumple solo en parte; si la cumple tal cual, lo esperable es un puntaje cerca del centro típico,"
          + " pero lo decide la evidencia, no el número. Los movimientos valen lo mismo: no hay un sesgo por defecto"
          + " hacia arriba, hacia abajo ni hacia el centro.\n"
          + "- Elegir el nivel y ubicar el puntaje son dos decisiones distintas. La regla A1 de la guía (ante la"
          + " duda, la inferior) se aplica solo entre dos anclas contiguas, al elegir el nivel; nunca para bajar el"
          + " puntaje dentro del rango del nivel que ya elegiste.\n"
          + "- La cita es la evidencia que sostiene el nivel; el puntaje dentro del rango lo fija la regla de"
          + " puntaje de arriba.\n"
          + "- No incluyas razonamiento fuera de justification ni otros campos.\n";

  private EvaluationTeamPrompt() { }

  /** @param sections secciones del prompt que ofrecen reglas para citar
   * @return la frase de la lista cerrada de ids que el evaluador puede citar, o
   *     vacío si las secciones no ofrecen ninguno */
  static String closedIds(String sections) {
    var ids = CitableRuleIds.inText(sections);
    if (ids.isEmpty()) {
      return "";
    }
    return " Lista cerrada de ids que podés citar: " + String.join(", ", ids) + ". Se citan tal cual figuran,"
        + " sin prefijos ni sufijos y sin inventar ids (nada de «docente:<tema>» ni «rubrica:<nivel>»); para"
        + " apoyarte en un ancla nombrala en justification.";
  }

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
    Map<String, ScoreBands> bands = bandsOf(dimensions);
    String context = baseContext(EvaluatorPrompt.dimensionLines(dimensions), bands,
        (guideSection == null ? "" : guideSection)
            + (teacherSection == null ? "" : teacherSection)
            + (skillSection == null ? "" : skillSection)
            + (rulesSection == null ? "" : rulesSection));
    String sections = (guideSection == null ? "" : guideSection) + (teacherSection == null ? "" : teacherSection)
        + (skillSection == null ? "" : skillSection) + (rulesSection == null ? "" : rulesSection);
    String prompt = OPENING + context + FORMAT.formatted(keys, TurnCitation.MAX_TEXT_LENGTH, closedIds(sections));
    return new EvaluatorPrompt.Rendered(prompt, weights, bands, context);
  }

  /** El contexto que leen igual A, B y el árbitro; esta es la única pieza
   * que lo arma.
   * @param rubricBlock rúbrica con sus anclas
   * @param bands rangos por clave en minúscula; vacío si no hay
   * @param extraSections guía, instrucciones, skills y pautas; vacío si no hay
   * @return el contexto base */
  public static String baseContext(String rubricBlock, Map<String, ScoreBands> bands, String extraSections) {
    return rubricBlock + ScoreBands.section(bands) + (extraSections == null ? "" : extraSections);
  }

  /** El contexto base de la calibración, donde la rúbrica viene armada como texto.
   * @param rubricText rúbrica tal como la ve el evaluador
   * @param extraSections instrucciones del docente, skills y perfil; vacío si no hay
   * @param bands rangos por clave en minúscula; vacío si no hay
   * @return el contexto base, el mismo que {@link #instructions} le da a A y B */
  public static String instructionsContext(String rubricText, String extraSections,
      Map<String, ScoreBands> bands) {
    return baseContext(rubricText + "\n", bands, extraSections);
  }

  /** @param dimensions dimensiones efectivas de la rúbrica
   * @return los rangos de puntaje por nivel de las dimensiones que tienen las
   *     tres anclas con nota de referencia, por clave en minúscula */
  static Map<String, ScoreBands> bandsOf(List<EffectiveDimension> dimensions) {
    Map<String, ScoreBands> bands = new LinkedHashMap<>();
    for (EffectiveDimension dimension : dimensions) {
      var anchors = dimension.anchors();
      if (anchors == null || anchors.low() == null || anchors.medium() == null || anchors.high() == null) {
        continue;
      }
      ScoreBands.of(java.util.Arrays.asList(anchors.low().referenceScore(), anchors.medium().referenceScore(),
          anchors.high().referenceScore()))
          .ifPresent(found -> bands.put(dimension.key().toLowerCase(Locale.ROOT), found));
    }
    return bands;
  }

  /** Texto de instrucciones del equipo cuando la rúbrica ya viene armada como
   * texto (la calibración): la misma apertura y el mismo formato con cita.
   * @param rubricText rúbrica tal como la ve el evaluador
   * @param keys claves de las dimensiones, exactamente las que tiene que devolver
   * @param extraSections instrucciones del docente, skills y perfil; vacío si no hay
   * @return las instrucciones del evaluador del equipo */
  public static String instructions(String rubricText, List<String> keys, String extraSections) {
    return instructions(rubricText, keys, extraSections, Map.of());
  }

  /** Como {@link #instructions(String, List, String)}, con los rangos.
   * @param rubricText rúbrica tal como la ve el evaluador
   * @param keys claves de las dimensiones que tiene que devolver
   * @param extraSections instrucciones, skills y perfil; vacío si no hay
   * @param bands rangos por clave en minúscula; vacío si no hay
   * @return las instrucciones del evaluador del equipo */
  public static String instructions(String rubricText, List<String> keys, String extraSections,
      Map<String, ScoreBands> bands) {
    String lowered = String.join(", ", keys.stream().map(key -> key.toLowerCase(Locale.ROOT)).toList());
    return OPENING + instructionsContext(rubricText, extraSections, bands)
        + FORMAT.formatted(lowered, TurnCitation.MAX_TEXT_LENGTH, closedIds(extraSections));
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
    return parse(text, rubric, turnCount, null);
  }

  /** @param text respuesta cruda del modelo
   * @param rubric prompt renderizado, con las dimensiones de la rúbrica
   * @param turnCount cantidad de turnos enviados, de {@link #turnCount}
   * @param ruleIds ids citables, contra los que se valida {@code rules}; nulo
   *     para no validar
   * @return la evaluación validada, un veredicto con cita por dimensión */
  public static TeamEvaluation parse(String text, EvaluatorPrompt.Rendered rubric, int turnCount,
      Collection<String> ruleIds) {
    List<String> keys = rubric.keys().stream().map(key -> key.toLowerCase(Locale.ROOT)).toList();
    return EvaluationTeamParser.parse(JsonObjectExtractor.extract(text), keys, turnCount, rubric.bands(), ruleIds);
  }

  /** Deja en el log los ids citados que no existen en la corrida.
   * @param log logger de quien llama
   * @param member miembro que respondió (A o B)
   * @param evaluation lectura ya validada */
  public static void logDiscardedRules(org.slf4j.Logger log, String member, TeamEvaluation evaluation) {
    evaluation.verdicts().values().stream().filter(verdict -> !verdict.discardedRules().isEmpty())
        .forEach(verdict -> log.warn("El evaluador {} citó reglas inexistentes en {}: {} (se descartan)", member,
            verdict.dimension(), verdict.discardedRules()));
  }
}
