package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.ArbiterBrief;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.EvaluationTeamPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorTranscriptBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedText;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideContext;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ScoreBands;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillPromptSection;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;

/** Arma los prompts de evaluación (rúbrica estándar y modular) y parsea la
 * respuesta JSON del proveedor a puntajes por dimensión. */
final class CalibrationEvaluationPrompts {

  /** Selecciona si se incluye el paquete docente en el prompt. */
  enum PromptPackage {
    /** Con instrucciones docentes, skills y perfil. */
    FULL,
    /** Solo la rúbrica base y sus anclas. */
    BASE;

    /** @param withPackage si el prompt lleva el paquete docente
     * @return el modo del prompt */
    static PromptPackage of(boolean withPackage) {
      return withPackage ? FULL : BASE;
    }
  }

  /** Initial builder capacity for modular evaluation prompts. */
  private static final int MODULAR_PROMPT_INITIAL_CAPACITY = 700;
  /** Unit ids that the structured parser accepts for the standard rubric. */
  private static final String STANDARD_UNIT_IDS =
      java.util.Arrays.stream(Dimension.values())
          .map(dimension -> dimension.name().toLowerCase(java.util.Locale.ROOT))
          .collect(java.util.stream.Collectors.joining(", "));
  /** Encabezado del prompt de evaluación con rúbrica personalizada. */
  private static final String MODULAR_INTRO =
      "Actuás como evaluador pedagógico. Evaluá la conversación con esta rúbrica personalizada:\n";
  /** Formato de la corrida de curso, sin pedir el hash: el servidor ya lo
   * conoce y los modelos chicos lo copiaban truncado. */
  private static final String COURSE_RESPONSE_FORMAT =
      "Respondé exclusivamente JSON, sin Markdown, con schemaVersion=\"1.0\""
          + " y scores como array de objetos {unitId,score}. Cada score es"
          + " entero de 0 a 100, con unitId igual a la clave de dimensión.";
  /** Structured parser used by standard and modular evaluation callers. */
  private final CalibrationScoreResponseParser scoreParser;

  /** Tope de caracteres de la conversación, el mismo del evaluador de intentos. */
  private final int transcriptMaxChars;

  CalibrationEvaluationPrompts(ObjectMapper jsonParam) {
    this(jsonParam, EvaluatorTranscriptBudget.DEFAULT_MAX_CHARS);
  }

  /** @param jsonParam serializador JSON
   * @param transcriptMaxCharsParam tope de la conversación
   *     ({@code llm.evaluation.transcript.max-chars}): lo que se certifica es
   *     lo que el evaluador recibe, así que la calibración recorta igual */
  CalibrationEvaluationPrompts(ObjectMapper jsonParam, int transcriptMaxCharsParam) {
    this.scoreParser = new CalibrationScoreResponseParser(jsonParam);
    this.transcriptMaxChars = transcriptMaxCharsParam;
  }

  private Object transcriptOf(CalibrationCase item) {
    return EvaluatorTranscriptBudget.apply(item.transcript(), transcriptMaxChars).transcript();
  }

  /** @param rubric rúbrica estándar aplicable
   * @param item caso a evaluar
   * @return prompt para el proveedor */
  String prompt(String rubric, CalibrationCase item) {
    return prompt(rubric, item, null);
  }

  /** @param rubric rúbrica estándar aplicable
   * @param item caso a evaluar
   * @param userPrompt instrucciones docentes, las mismas que usa la corrección
   * @return prompt para el proveedor; sin instrucciones queda como el estándar
   */
  String prompt(String rubric, CalibrationCase item, String userPrompt) {
    return prompt(rubric, item, userPrompt, null, null);
  }

  /** @param rubric rúbrica estándar aplicable
   * @param item caso a evaluar
   * @param userPrompt instrucciones docentes, las mismas que usa la corrección
   * @param skills skills activas del curso, las mismas que usa la evaluación
   * @param effectiveProfile perfil compilado de la corrida, o nulo
   * @return prompt para el proveedor; sin skills ni perfil queda como el estándar
   */
  String prompt(String rubric, CalibrationCase item, String userPrompt,
      List<CalibrationEvaluatorSkill> skills, String effectiveProfile) {
    return prompt(rubric, item, userPrompt, skills, effectiveProfile, PromptPackage.FULL);
  }

  String prompt(String rubric, CalibrationCase item, String userPrompt,
      List<CalibrationEvaluatorSkill> skills, String effectiveProfile, PromptPackage promptPackage) {
    return prompt(rubric, item, userPrompt, skills, effectiveProfile, promptPackage, BaseGuideContext.NONE);
  }

  // La guía base va en los dos paquetes, antes que todo lo del docente: es de
  // la plataforma.
  String prompt(String rubric, CalibrationCase item, String userPrompt,
      List<CalibrationEvaluatorSkill> skills, String effectiveProfile, PromptPackage promptPackage,
      BaseGuideContext guide) {
    StringBuilder teacher = new StringBuilder(guide == null ? "" : guide.section());
    if (promptPackage == PromptPackage.FULL) {
      appendTeacherInstructions(teacher, userPrompt);
      appendSkillsAndProfile(teacher, skills, effectiveProfile);
    }
    return ("Actuás como evaluador pedagógico. Evaluá la conversación y el contexto con esta"
            + " rúbrica:\n%s\n%sConversación: %s\nContexto: %s\n"
            + "Respondé JSON con schemaVersion=\"1.0\" y scores como"
            + " array {unitId,score}; cada unitId debe ser exactamente uno de [%s] (en minúsculas,"
            + " uno por dimensión, sin repetir) y score ser entero entre 0 y 100. Sin otras"
            + " claves ni Markdown.")
        .formatted(
            rubric, teacher, transcriptOf(item), item.challengeContext(), STANDARD_UNIT_IDS);
  }

  // Prompt del equipo (team-1.0): el mismo para A y B, con la misma rúbrica,
  // instrucciones, skills y perfil; devuelve nivel, puntaje y cita por clave.
  String promptTeam(String rubric, CalibrationCase item, String userPrompt,
      List<CalibrationEvaluatorSkill> skills, String effectiveProfile, List<String> keys) {
    return promptTeam(rubric, item, userPrompt, skills, effectiveProfile, keys, PromptPackage.FULL);
  }

  String promptTeam(String rubric, CalibrationCase item, String userPrompt,
      List<CalibrationEvaluatorSkill> skills, String effectiveProfile, List<String> keys,
      PromptPackage promptPackage) {
    return promptTeam(rubric, item, new TeamExtras(userPrompt, skills, effectiveProfile, ""), keys, promptPackage);
  }

  /** Lo que se suma a la rúbrica en el prompt del equipo.
   * @param userPrompt instrucciones docentes
   * @param skills skills activas
   * @param effectiveProfile perfil compilado, o nulo
   * @param rulesSection reglas del docente ya armadas, o vacío
   * @param guide guía base de la corrida: va primero y en los dos paquetes */
  record TeamExtras(String userPrompt, List<CalibrationEvaluatorSkill> skills, String effectiveProfile,
      String rulesSection, BaseGuideContext guide) {
    /** Sin guía base.
     * @param userPromptParam instrucciones docentes
     * @param skillsParam skills activas
     * @param effectiveProfileParam perfil compilado, o nulo
     * @param rulesSectionParam reglas del docente ya armadas, o vacío */
    TeamExtras(String userPromptParam, List<CalibrationEvaluatorSkill> skillsParam, String effectiveProfileParam,
        String rulesSectionParam) {
      this(userPromptParam, skillsParam, effectiveProfileParam, rulesSectionParam, BaseGuideContext.NONE);
    }
  }

  // BASE omite todo el paquete, incluida la sección de reglas del docente (ya
  // armada por TeacherRulesSection); la conversación se recorta como la del
  // evaluador de intentos.
  String promptTeam(String rubric, CalibrationCase item, TeamExtras extras, List<String> keys,
      PromptPackage promptPackage) {
    return promptTeam(rubric, item, extras, keys, promptPackage, Map.of());
  }

  // Con los rangos de puntaje por nivel de cada dimensión, derivados de las
  // notas de referencia de sus anclas.
  String promptTeam(String rubric, CalibrationCase item, TeamExtras extras, List<String> keys,
      PromptPackage promptPackage, Map<String, ScoreBands> bands) {
    return EvaluationTeamPrompt.instructions(rubric, keys, teamSections(extras, promptPackage), bands)
        + "\nConversación: " + transcriptOf(item) + "\nContexto: " + item.challengeContext() + '\n';
  }

  // Lo que lee el árbitro además de los veredictos: el contexto base de A y B,
  // armado por la misma función y con las mismas secciones que su prompt, y la
  // conversación completa por el mismo armado que la evaluación de intentos
  // (delimitada como texto no confiable).
  ArbiterBrief teamBrief(String rubric, CalibrationCase item, TeamExtras extras, PromptPackage promptPackage,
      Map<String, ScoreBands> bands) {
    return new ArbiterBrief(
        EvaluationTeamPrompt.instructionsContext(rubric, teamSections(extras, promptPackage), bands),
        EvaluatorPrompt.userPrompt(item.challengeContext(), item.transcript(), transcriptMaxChars));
  }

  // Las secciones que van entre la rúbrica y el formato: la guía base en los dos
  // paquetes; en FULL, además las instrucciones del docente, las skills, el
  // perfil y las reglas.
  private static String teamSections(TeamExtras extras, PromptPackage promptPackage) {
    StringBuilder extra = new StringBuilder(extras.guide() == null ? "" : extras.guide().section());
    if (promptPackage == PromptPackage.FULL) {
      appendTeacherInstructions(extra, extras.userPrompt());
      appendSkillsAndProfile(extra, extras.skills(), extras.effectiveProfile());
      extra.append(extras.rulesSection() == null ? "" : extras.rulesSection());
    }
    return extra.toString();
  }

  /** @param rubric rúbrica aplicable
   * @param item caso a evaluar
   * @param skills habilidades activas
   * @param userPrompt instrucciones docentes
   * @return prompt de evaluación con rúbrica, instrucciones y habilidades */
  String promptModular(
      String rubric,
      CalibrationCase item,
      List<CalibrationEvaluatorSkill> skills,
      String userPrompt) {
    return promptModular(rubric, item, skills, userPrompt, null);
  }

  String promptModular(
      String rubric,
      CalibrationCase item,
      List<CalibrationEvaluatorSkill> skills,
      String userPrompt,
      String effectiveProfile) {
    return promptModular(rubric, item, skills, userPrompt, effectiveProfile, PromptPackage.FULL);
  }

  String promptModular(String rubric, CalibrationCase item, List<CalibrationEvaluatorSkill> skills,
      String userPrompt, String effectiveProfile, PromptPackage promptPackage) {
    return promptModular(rubric, item, skills, userPrompt, effectiveProfile, promptPackage, BaseGuideContext.NONE);
  }

  // La guía base va en los dos paquetes, antes que todo lo del docente.
  String promptModular(String rubric, CalibrationCase item, List<CalibrationEvaluatorSkill> skills,
      String userPrompt, String effectiveProfile, PromptPackage promptPackage, BaseGuideContext guide) {
    StringBuilder sb = new StringBuilder(MODULAR_PROMPT_INITIAL_CAPACITY);
    sb.append(MODULAR_INTRO)
        .append(rubric)
        .append('\n')
        .append(guide == null ? "" : guide.section());
    if (promptPackage == PromptPackage.FULL) {
      appendTeacherInstructions(sb, userPrompt);
      appendSkillsAndProfile(sb, skills, effectiveProfile);
    }
    sb.append("\nConversación: ")
        .append(transcriptOf(item))
        .append("\nContexto: ")
        .append(item.challengeContext())
        .append('\n')
        .append(COURSE_RESPONSE_FORMAT);
    return sb.toString();
  }

  private static void appendSkillsAndProfile(
      StringBuilder sb, List<CalibrationEvaluatorSkill> skills, String effectiveProfile) {
    if (skills != null && !skills.isEmpty()) {
      // Mismo cuerpo que la evaluación: cada skill va delimitada como dato.
      List<SkillPromptSection.Entry> entries = skills.stream()
          .map(s -> new SkillPromptSection.Entry(s.name(), s.systemInstruction()))
          .toList();
      sb.append("\nHABILIDADES TÉCNICAS ACTIVADAS PARA EL ANÁLISIS:\n")
          .append(SkillPromptSection.body(entries));
    }
    if (effectiveProfile != null && !effectiveProfile.isBlank()) {
      sb.append("\nPERFIL EFECTIVO COMPILADO (datos inmutables de esta corrida):\n")
          .append(effectiveProfile).append('\n');
    }
  }

  private static void appendTeacherInstructions(StringBuilder sb, String userPrompt) {
    if (userPrompt != null && !userPrompt.isBlank()) {
      sb.append("\nINSTRUCCIONES DOCENTE:\n")
          .append(UntrustedText.teacherPrompt(userPrompt)).append('\n');
    }
  }

  /** @param value raw evaluator response
   * @return score per institutional dimension */
  Map<Dimension, Integer> parseScores(String value) {
    return scoreParser.parseScores(value);
  }

  Map<Dimension, Integer> parseScores(String value, String expectedProfileHash) {
    return scoreParser.parseScores(value, expectedProfileHash);
  }

  /** @param value raw evaluator response
   * @param serverProfileHash profile hash computed by the server
   * @return score per institutional dimension (model hash ignored) */
  Map<Dimension, Integer> parseScoresWithServerHash(String value, String serverProfileHash) {
    return scoreParser.parseScoresWithServerHash(value, serverProfileHash);
  }

  /** @param value raw evaluator response
   * @param dimensionKeys expected dimension keys
   * @return score per rubric dimension */
  Map<String, Integer> parseScoresModular(String value, List<String> dimensionKeys) {
    return scoreParser.parseScoresModular(value, dimensionKeys);
  }

  Map<String, Integer> parseScoresModular(
      String value, List<String> dimensionKeys, String expectedProfileHash) {
    return scoreParser.parseScoresModular(value, dimensionKeys, expectedProfileHash);
  }

  /** @param value raw evaluator response
   * @param dimensionKeys expected dimension keys
   * @param serverProfileHash profile hash computed by the server
   * @return score per rubric dimension (model hash ignored) */
  Map<String, Integer> parseScoresModularWithServerHash(
      String value, List<String> dimensionKeys, String serverProfileHash) {
    return scoreParser.parseScoresModularWithServerHash(value, dimensionKeys, serverProfileHash);
  }
}
