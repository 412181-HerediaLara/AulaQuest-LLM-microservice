package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.EvaluationTeamPrompt;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.EvaluationTeamRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.TeacherRulesSection;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.TeamEvaluationException;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.TeamResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.AttemptScore;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideContext;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Evalúa un intento con el equipo (A escalonado con el perfil de la
 * calibración, B en paralelo y el árbitro donde difieren), con el mismo prompt
 * y las mismas skills para todos, y deja la nota lista para publicar. */
final class TeamScoring {
  /** Logger de las evaluaciones que corrieron sin parte del equipo. */
  private static final Logger LOG = LoggerFactory.getLogger(TeamScoring.class);

  /** Equipo, perfil por defecto y retención. */
  private final EvaluationTeamFlow team;
  /** Elige el perfil de la corrida que rige. */
  private final EvaluationRubricChoice choice;
  /** Rechaza justificaciones que filtran la rúbrica o las skills. */
  private final EvaluatorOutputGuard guard;
  /** Timeout de cada llamada del perfil legacy. */
  private final Duration legacyTimeout;
  /** Tope de caracteres de la transcripción que va al modelo. */
  private final int transcriptMaxChars;

  /** @param teamParam equipo, perfil por defecto y retención
   * @param choiceParam elige el perfil de la corrida que rige
   * @param guardParam rechaza justificaciones que filtran la rúbrica
   * @param legacyTimeoutParam timeout de cada llamada del perfil legacy
   * @param transcriptMaxCharsParam tope de la transcripción */
  TeamScoring(EvaluationTeamFlow teamParam, EvaluationRubricChoice choiceParam, EvaluatorOutputGuard guardParam,
      Duration legacyTimeoutParam, int transcriptMaxCharsParam) {
    this.team = teamParam;
    this.choice = choiceParam;
    this.guard = guardParam;
    this.legacyTimeout = legacyTimeoutParam;
    this.transcriptMaxChars = transcriptMaxCharsParam;
  }

  /** @param chosen rúbrica y calibración que rigen
   * @param rubric rúbrica efectiva
   * @param teacherPrompt instrucciones docentes de esa calibración, o vacío
   * @param directives skills activas del curso
   * @param sensitive textos que no pueden aparecer en las justificaciones */
  record Inputs(EvaluationRubricChoice.Choice chosen, EffectiveRubric rubric, String teacherPrompt,
      EvaluatorSkillDirectives.Resolved directives, List<String> sensitive) { }

  /** @param result lo que dejó el equipo
   * @param explained puntajes, justificaciones y confianza a publicar
   * @param score nota a publicar
   * @param systemPrompt prompt de sistema efectivo que vieron los evaluadores */
  record Scored(TeamResult result, ExplainedEvaluatorPrompt.ExplainedScores explained, AttemptScore score,
      String systemPrompt) { }

  /** @param attempt intento a evaluar
   * @param usable transcripción que llega al modelo
   * @param inputs rúbrica, calibración y skills
   * @return la nota del equipo lista para publicar
   * @throws TeamEvaluationException si A no dejó repeticiones válidas o su
   *     justificación no es publicable */
  Scored run(ClosedAttempt attempt, JsonNode usable, Inputs inputs) {
    EvaluationProfile profile = choice.profileOf(inputs.chosen(), team.defaultProfile(), legacyTimeout);
    // Las reglas del docente salen de la foto congelada que gobierna.
    var frozen = team.frozenRules(inputs.chosen().runId(), attempt.courseCohortId());
    // La guía base es la de la calibración que gobierna (la que se certificó);
    // sin calibración, la vigente.
    BaseGuideContext guide = team.baseGuide(inputs.chosen().runId());
    var rubric = EvaluationTeamPrompt.render(inputs.rubric().dimensions(), inputs.directives().section(),
        ExplainedEvaluatorPrompt.teacherSection(inputs.teacherPrompt()), TeacherRulesSection.of(frozen),
        guide.section());
    var screened = EvaluatorTranscriptScreen.screen(usable);
    var userPrompt = EvaluatorPrompt.userPrompt(AssistedTranscriptProfile.of(usable).asContext(),
        screened.sanitized(), transcriptMaxChars);
    var request = new EvaluationTeamRunner.Request(rubric, userPrompt,
        EvaluationTeamPrompt.turnCount(screened.sanitized()), profile,
        withTeacherRules(EvaluationTeamFlow.rulesOf(inputs.rubric().dimensions(),
            inputs.directives().instructions()), frozen, guide), team.defaultProfile(), guide,
        team.certifiedDeployments(inputs.chosen().runId()));
    TeamResult result = AiCallScope.with(
        new AiCallAttribution(AiCallDomain.EVALUATOR, attempt.courseCohortId(), attempt.learnerId()),
        () -> team.teamRunner().evaluate(request));
    if (!result.degraded().isEmpty()) {
      LOG.warn("Intento {} evaluado sin parte del equipo {}", attempt.attemptId(), result.degraded());
    }
    return scored(result, rubric, inputs);
  }

  private static List<ArbiterRule> withTeacherRules(List<ArbiterRule> base, List<FrozenRule> frozen,
      BaseGuideContext guide) {
    List<ArbiterRule> all = new ArrayList<>(guide.arbiterRules());
    all.addAll(base);
    all.addAll(TeacherRulesSection.arbiterRules(frozen));
    return List.copyOf(all);
  }

  private Scored scored(TeamResult result, EvaluatorPrompt.Rendered rubric, Inputs inputs) {
    try {
      // Las justificaciones salen en el evento y las ve el alumno: si copian la
      // rúbrica, el prompt o las skills, la respuesta no se acepta y se difiere.
      guard.requireNoLeak(result.explanation().justifications(), inputs.rubric().dimensions(), inputs.sensitive());
      AttemptScore score = result.overall() == null
          ? AttemptScore.of(result.published(), rubric.weights())
          : new AttemptScore(result.overall(), result.published());
      var explained = new ExplainedEvaluatorPrompt.ExplainedScores(
          result.published(), result.explanation().justifications(), result.explanation().confidence());
      return new Scored(result, explained, score, rubric.systemPrompt());
    } catch (RuntimeException invalid) {
      throw new TeamEvaluationException(TeamEvaluationException.Kind.INVALID_RESPONSE,
          "la respuesta del equipo no es aceptable: " + invalid.getMessage(), invalid);
    }
  }
}
