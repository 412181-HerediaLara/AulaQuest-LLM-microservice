package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationCaseEvaluator.CaseSlot;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationCaseEvaluator.EvaluationRun;
import ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideService;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.ArbiterBrief;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.TeacherGuidelines;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.TeacherRulesSection;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideContext;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.CitableRuleIds;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ScoreBands;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamDimensionOutcome;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Calibración con el equipo completo: arma el equipo del curso, resuelve cada
 * caso con A, B y el árbitro y deja guardado lo que leyó cada miembro. */
final class CalibrationTeamCases implements AutoCloseable {
  /** Etapa de la corrida institucional, que califica al candidato a A. */
  private static final String STAGE_PLATFORM = "PLATFORM";
  /** Resuelve cada caso con el equipo. */
  private final CalibrationTeamEvaluator evaluator;
  /** Prompts de evaluación. */
  private final CalibrationEvaluationPrompts prompts;
  /** Serializador de la evidencia. */
  private final ObjectMapper json;
  /** Persistencia de la corrida. */
  private final CalibrationRunExecutionPort runs;
  /** B y árbitro asignados al curso; nulo cuando no hay equipo (A solo). */
  private CalibrationTeamResolver resolver;
  /** Reglas del docente congeladas con la corrida; nulo sin memoria. */
  private CourseEvaluatorRulesPort rules;
  /**
   * Guía base de la organización, para los ensayos que no son una corrida; nulo
   * si no hay.
   */
  private BaseGuideService guides;

  CalibrationTeamCases(CalibrationCaseEvaluator caseEvaluator, CalibrationEvaluationPrompts promptsParam,
      ObjectMapper jsonParam, CalibrationRunExecutionPort runsParam) {
    this.evaluator = new CalibrationTeamEvaluator(caseEvaluator);
    this.prompts = promptsParam;
    this.json = jsonParam;
    this.runs = runsParam;
  }

  void useResolver(CalibrationTeamResolver resolverParam) {
    this.resolver = resolverParam;
  }

  // La calibración de un curso certifica al equipo; la institucional califica al
  // candidato a evaluador A y no usa equipo.
  void useRules(CourseEvaluatorRulesPort rulesParam) {
    this.rules = rulesParam;
  }

  void useGuides(BaseGuideService guidesParam) {
    this.guides = guidesParam;
  }

  // La guía de la corrida la trae quien llama (la que congeló al empezar). Un
  // ensayo no es una corrida: usa la vigente de la organización, como la
  // evaluación sin calibración.
  private BaseGuideContext guideOf(CalibrationRunExecution execution, ProfileInputs inputs) {
    if (inputs.guide().present() || guides == null) {
      return inputs.guide();
    }
    return guides.forEvaluation(execution.run().identity().id());
  }

  // Las reglas de la foto congelada al iniciar la corrida, no las vigentes.
  private List<FrozenRule> frozenRules(CalibrationRunExecution execution) {
    return rules == null || execution.courseId() == null ? List.of()
        : rules.frozenRulesFor(execution.run().identity().id(), execution.courseId());
  }

  boolean applies(CalibrationRunExecution execution) {
    return resolver != null && execution.courseId() != null
        && !STAGE_PLATFORM.equals(execution.run().identity().stage());
  }

  CalibrationTeam teamOf(CalibrationRunExecution execution) {
    return applies(execution) ? resolver.resolve(execution.courseId()) : CalibrationTeam.NONE;
  }

  // Resuelve el caso con A, B y el árbitro (mismo prompt team-1.0, mismas skills,
  // mismo perfil) y le pone a cada dimensión el nivel de la referencia.
  CalibrationTeamEvaluator.Resolved resolve(CaseSlot slot, EvaluationRun run, CalibrationCase item,
      ProfileInputs inputs, CalibrationTeam team, Map<String, Integer> human) {
    return resolve(slot, run, item, inputs, team, human, CalibrationEvaluationPrompts.PromptPackage.FULL);
  }

  CalibrationTeamEvaluator.Resolved resolve(CaseSlot slot, EvaluationRun run, CalibrationCase item,
      ProfileInputs inputs, CalibrationTeam team, Map<String, Integer> human,
      CalibrationEvaluationPrompts.PromptPackage promptPackage) {
    return resolve(slot, run, item, inputs, team, human,
        new EvaluationRules(promptPackage, frozenRules(run.execution())));
  }

  // Como la corrida, pero con las reglas del docente que da quien llama: el
  // ensayo no es una corrida y no tiene foto congelada.
  CalibrationTeamEvaluator.Resolved resolve(CaseSlot slot, EvaluationRun run, CalibrationCase item,
      ProfileInputs inputs, CalibrationTeam team, Map<String, Integer> human, EvaluationRules evaluationRules) {
    CalibrationRunExecution execution = run.execution();
    TeamPrompt built = promptOf(execution, item, inputs, guideOf(execution, inputs), evaluationRules);
    var resolved = evaluator.resolve(slot, run, team, new CalibrationTeamEvaluator.Request(item, inputs.keys(),
        built.prompt(), built.arbiterRules(), built.bands(),
        CitableRuleIds.of(List.of(), inputs.effective()), built.brief()));
    return new CalibrationTeamEvaluator.Resolved(resolved.repeated(),
        CalibrationTeamReport.withReference(resolved.outcomes(), human, execution.scoring().anchorScores()),
        resolved.prompts());
  }

  /** El prompt team-1.0 de un caso y lo que lo acompaña, tal como lo reciben A y B.
   * @param prompt prompt de evaluación con rúbrica, rangos, guía, pautas y la conversación
   * @param arbiterRules reglas que el árbitro puede citar
   * @param bands rangos de puntaje por nivel de cada dimensión
   * @param brief el mismo contexto base y la misma conversación, tal como los lee el árbitro */
  record TeamPrompt(String prompt, List<ArbiterRule> arbiterRules, Map<String, ScoreBands> bands,
      ArbiterBrief brief) { }

  // Arma el prompt del caso y las reglas del árbitro: lo único que resolve()
  // hace antes de llamar a los modelos, aparte para poder verlo tal cual.
  TeamPrompt promptOf(CalibrationRunExecution execution, CalibrationCase item, ProfileInputs inputs,
      BaseGuideContext guide, EvaluationRules evaluationRules) {
    CalibrationEvaluationPrompts.PromptPackage promptPackage = evaluationRules.promptPackage();
    List<FrozenRule> frozen = evaluationRules.frozen();
    String rubric = execution.content().rubric();
    Map<String, ScoreBands> bands = bandsOf(execution.scoring().anchorScores());
    boolean full = promptPackage != CalibrationEvaluationPrompts.PromptPackage.BASE;
    // Las pautas D1… del perfil van como sección legible (una por línea, con id), no como JSON escapado.
    var pautas = full ? TeacherGuidelines.from(inputs.effective())
        : new TeacherGuidelines.Extracted(List.of(), inputs.effective());
    var extras = new CalibrationEvaluationPrompts.TeamExtras(
        execution.content().userPrompt(), inputs.skills(), pautas.profile(),
        TeacherGuidelines.section(pautas.guidelines(), frozen), guide);
    String prompt = prompts.promptTeam(rubric, item, extras, inputs.keys(), promptPackage, bands);
    ArbiterBrief brief = prompts.teamBrief(rubric, item, extras, promptPackage, bands);
    // La guía base es de la plataforma: sus reglas se pueden citar también en
    // el paquete BASE.
    List<ArbiterRule> arbiterRules = new ArrayList<>(
        CalibrationArbiterRules.of(rubric, full ? inputs.skills() : List.of()));
    arbiterRules.addAll(guide.arbiterRules());
    if (full) {
      arbiterRules.addAll(TeacherGuidelines.arbiterRules(pautas.guidelines()));
      arbiterRules.addAll(TeacherRulesSection.arbiterRules(frozen));
    }
    return new TeamPrompt(prompt, List.copyOf(arbiterRules), bands, brief);
  }

  // Las notas de referencia de las anclas (ascendentes) de cada dimensión con
  // tres niveles, por clave en minúscula: son el centro de cada rango.
  static Map<String, ScoreBands> bandsOf(Map<String, List<Integer>> anchorScores) {
    Map<String, ScoreBands> bands = new java.util.LinkedHashMap<>();
    if (anchorScores != null) {
      anchorScores.forEach((key, scores) -> ScoreBands.of(scores)
          .ifPresent(found -> bands.put(key.toLowerCase(java.util.Locale.ROOT), found)));
    }
    return bands;
  }

  /** Lo que comparten A, B y el árbitro además de la rúbrica.
   * @param skills skills activas
   * @param effective perfil compilado, o nulo
   * @param keys claves de dimensión
   * @param guide guía base con la que se evalúa; vacía si quien llama no la define */
  record ProfileInputs(List<CalibrationEvaluatorSkill> skills, String effective, List<String> keys,
      BaseGuideContext guide) {
    // La guía ausente es NONE, nunca nula.
    ProfileInputs {
      java.util.Objects.requireNonNull(guide, "guide");
    }

    /** Sin guía propia: la resuelve el ensayo.
     * @param skillsParam skills activas
     * @param effectiveParam perfil compilado, o nulo
     * @param keysParam claves de dimensión */
    ProfileInputs(List<CalibrationEvaluatorSkill> skillsParam, String effectiveParam, List<String> keysParam) {
      this(skillsParam, effectiveParam, keysParam, BaseGuideContext.NONE);
    }
  }

  /** Cómo se evalúa un caso con el equipo: paquete de prompt y reglas del docente.
   * @param promptPackage paquete de prompt del evaluador
   * @param frozen reglas del docente que aplican al caso */
  record EvaluationRules(CalibrationEvaluationPrompts.PromptPackage promptPackage, List<FrozenRule> frozen) { }

  List<TeamDimensionOutcome> read(String stored) {
    return CalibrationTeamReport.read(json, stored);
  }

  // Guarda con el caso lo que leyó el equipo; devuelve si el caso quedó en duda.
  boolean save(UUID runId, CalibrationCase item, List<TeamDimensionOutcome> outcomes)
      throws JsonProcessingException {
    if (outcomes.isEmpty()) {
      return false;
    }
    runs.saveTeamEvidence(runId, item.id(), CalibrationTeamReport.evidence(json, outcomes));
    return outcomes.stream().anyMatch(TeamDimensionOutcome::doubtful);
  }

  // Deja con la corrida lo que leyeron A, B y el árbitro en el caso: el hash de
  // cada prompt y el texto del de A/B, que el árbitro arma con los desacuerdos y
  // por eso solo deja hash. El prompt del primer caso queda además como prompt
  // efectivo de la corrida.
  void savePrompts(UUID runId, CalibrationCase item, boolean firstCase,
      CalibrationRunExecutionPort.TeamPrompts teamPrompts) {
    if (teamPrompts == null) {
      return;
    }
    runs.saveTeamPrompts(runId, item.id(), teamPrompts, firstCase);
  }

  // Política de inferencia de la corrida y, si certifica un equipo, qué miembros
  // certificó, si estaba completo y cuántos casos quedaron en duda.
  String policyJson(EvaluationRun run, CalibrationTeam team, int doubtfulCases) throws JsonProcessingException {
    Map<String, Object> policyView = new LinkedHashMap<>(run.settings().auditView());
    // La versión y el hash de la guía base con la que se certifica quedan en el
    // perfil de la corrida.
    BaseGuideContext guide = guides == null || run.execution().courseId() == null ? BaseGuideContext.NONE
        : guides.forRun(run.execution().run().identity().id());
    if (guide.present()) {
      policyView.put("baseGuide", Map.of("version", guide.number(), "hash", guide.hash()));
    }
    if (applies(run.execution())) {
      policyView.put("team", CalibrationTeamReport.summary(team, run.usage(), doubtfulCases));
    }
    return json.writeValueAsString(policyView);
  }

  @Override
  public void close() {
    evaluator.close();
  }
}
