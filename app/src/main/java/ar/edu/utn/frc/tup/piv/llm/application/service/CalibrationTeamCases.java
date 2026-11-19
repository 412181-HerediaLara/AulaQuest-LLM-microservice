package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationCaseEvaluator.CaseSlot;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationCaseEvaluator.EvaluationRun;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.TeacherRulesSection;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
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
    CalibrationEvaluationPrompts.PromptPackage promptPackage = evaluationRules.promptPackage();
    List<FrozenRule> frozen = evaluationRules.frozen();
    CalibrationRunExecution execution = run.execution();
    String rubric = execution.content().rubric();
    String prompt = prompts.promptTeam(rubric, item, new CalibrationEvaluationPrompts.TeamExtras(
        execution.content().userPrompt(), inputs.skills(), inputs.effective(), TeacherRulesSection.of(frozen)),
        inputs.keys(), promptPackage);
    boolean full = promptPackage != CalibrationEvaluationPrompts.PromptPackage.BASE;
    List<ArbiterRule> arbiterRules = new ArrayList<>(
        CalibrationArbiterRules.of(rubric, full ? inputs.skills() : List.of()));
    if (full) {
      arbiterRules.addAll(TeacherRulesSection.arbiterRules(frozen));
    }
    var resolved = evaluator.resolve(slot, run, team, new CalibrationTeamEvaluator.Request(item, inputs.keys(),
        prompt, List.copyOf(arbiterRules)));
    return new CalibrationTeamEvaluator.Resolved(resolved.repeated(),
        CalibrationTeamReport.withReference(resolved.outcomes(), human, execution.scoring().anchorScores()));
  }

  /** Lo que comparten A, B y el árbitro además de la rúbrica.
   * @param skills skills activas
   * @param effective perfil compilado, o nulo
   * @param keys claves de dimensión */
  record ProfileInputs(List<CalibrationEvaluatorSkill> skills, String effective, List<String> keys) { }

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

  // Política de inferencia de la corrida y, si certifica un equipo, qué miembros
  // certificó, si estaba completo y cuántos casos quedaron en duda.
  String policyJson(EvaluationRun run, CalibrationTeam team, int doubtfulCases) throws JsonProcessingException {
    Map<String, Object> policyView = new LinkedHashMap<>(run.settings().auditView());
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
