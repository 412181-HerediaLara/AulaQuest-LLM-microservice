package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.CertifiedDeployments;
import ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationDoubtPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideService;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.EvaluationTeamRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.TeamResult;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideContext;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Lo que el evaluador de intentos necesita para trabajar con el equipo: el
 * ejecutor de A, B y el árbitro; el perfil por defecto de una rúbrica sin
 * calibración; las reglas que el árbitro puede citar; y la retención de una
 * nota dudosa (plazo y registro de la duda). */
@Component
public class EvaluationTeamFlow {
  /** Prefijo del identificador de las reglas de la rúbrica. */
  static final String RUBRIC_RULE = "rubric:";
  /** Prefijo del identificador de las reglas de las skills. */
  static final String SKILL_RULE = "skill:";

  /** Ejecuta A, B y el árbitro. */
  private final EvaluationTeamRunner runner;
  /** Fuente del perfil por defecto de la configuración. */
  private final CalibrationInferencePolicy policy;
  /** Registro de las dudas. */
  private final EvaluationDoubtPort doubts;
  /** Hasta cuándo se retiene una nota dudosa, según el plazo de Motor. */
  private final ReviewHoldPolicy holdPolicy;
  /** Organización de la operación en curso, dueña de la duda. */
  private final OrganizationScopeContext organizationScope;
  /** Reglas del docente congeladas con la calibración; nulo si no hay memoria. */
  private CourseEvaluatorRulesPort rules;
  /**
   * Guía base de la organización y la que congeló cada calibración; nulo si no
   * está disponible.
   */
  private BaseGuideService guides;
  /** Calibración vigente, de donde salen los despliegues certificados; nulo si
   * no está disponible. */
  private CalibratedRubricPort calibrated;

  /** @param runnerParam ejecutor del equipo
   * @param policyParam fuente del perfil por defecto
   * @param doubtsParam registro de las dudas
   * @param holdPolicyParam política de retención de la nota dudosa
   * @param organizationScopeParam organización de la operación en curso */
  public EvaluationTeamFlow(EvaluationTeamRunner runnerParam, CalibrationInferencePolicy policyParam,
      EvaluationDoubtPort doubtsParam, ReviewHoldPolicy holdPolicyParam,
      OrganizationScopeContext organizationScopeParam) {
    this.runner = runnerParam;
    this.policy = policyParam;
    this.doubts = doubtsParam;
    this.holdPolicy = holdPolicyParam;
    this.organizationScope = organizationScopeParam;
  }


  /** @param rulesParam reglas congeladas del docente */
  @Autowired(required = false)
  void setRules(CourseEvaluatorRulesPort rulesParam) {
    this.rules = rulesParam;
  }

  /** @param guidesParam guía base de la organización */
  @Autowired(required = false)
  void setBaseGuides(BaseGuideService guidesParam) {
    this.guides = guidesParam;
  }

  /** @param calibratedParam calibración vigente */
  @Autowired(required = false)
  void setCalibrated(CalibratedRubricPort calibratedParam) {
    this.calibrated = calibratedParam;
  }

  /**
   * @param calibrationRunId calibración que gobierna, o nulo
   * @return los despliegues con que se certificó el equipo de esa calibración;
   *     sin calibración, ninguno (rigen las asignaciones de las funciones)
   */
  CertifiedDeployments certifiedDeployments(UUID calibrationRunId) {
    return calibrated == null || calibrationRunId == null ? CertifiedDeployments.NONE
        : calibrated.certifiedDeploymentsOf(calibrationRunId);
  }

  /**
   * @param calibrationRunId calibración que gobierna, o nulo
   * @return la guía base con la que se certificó esa calibración; sin
   *     calibración, la vigente de la organización
   */
  BaseGuideContext baseGuide(UUID calibrationRunId) {
    return guides == null ? BaseGuideContext.NONE : guides.forEvaluation(calibrationRunId);
  }

  /** @param calibrationRunId calibración que gobierna, o nulo
   * @param courseId curso dueño de esa calibración
   * @return las reglas de la foto congelada de esa calibración (nunca las
   *     vigentes del curso); vacío si no hay calibración */
  List<FrozenRule> frozenRules(UUID calibrationRunId, UUID courseId) {
    return rules == null || calibrationRunId == null ? List.of() : rules.frozenRulesFor(calibrationRunId, courseId);
  }

  /** @return ejecutor del equipo */
  EvaluationTeamRunner teamRunner() {
    return runner;
  }

  /** @return perfil por defecto de la configuración, para la rúbrica
   *     institucional que no tiene calibración */
  EvaluationProfile defaultProfile() {
    return policy.defaultProfile();
  }

  /** La duda de una evaluación recién publicada.
   * @param doubt lo que dejó el equipo
   * @param evaluationId evaluación publicada que se retiene
   * @param calibrationRunId calibración que rigió, o nulo */
  record Held(TeamResult.Doubt doubt, UUID evaluationId, UUID calibrationRunId) { }

  // Registra la duda en la misma transacción que la evaluación publicada:
  // UNDER_REVIEW con su plazo o, sin dato de cierre o sin margen, NOT_HELD.
  /** @param attempt intento evaluado
   * @param held la duda y la evaluación que la origina
   * @param deferredSince cuándo se difirió por primera vez, o nulo
   * @param now instante de la evaluación
   * @return hasta cuándo se retiene la nota, o vacío si se publica ya */
  Optional<Instant> hold(ClosedAttempt attempt, Held held, Instant deferredSince, Instant now) {
    var identity = new EvaluationDoubt.Identity(attempt.attemptId(), held.evaluationId());
    var scope = new EvaluationDoubt.Scope(organizationScope.organizationForWrite(), attempt.courseCohortId(),
        attempt.challengeId(), held.calibrationRunId());
    var evidence = new EvaluationDoubt.Evidence(
        held.doubt().repetitions().stream()
            .map(r -> new EvaluationDoubt.Repetition(r.finalScore(), r.dimensions()))
            .toList(),
        held.doubt().dimensions(), held.doubt().team());
    // Un diferido no trae el cierre: vale cuándo entró en la cola.
    Optional<Instant> due = holdPolicy.dueAt(scope.organizationId(),
        attempt.closedAt() != null ? attempt.closedAt() : deferredSince, now);
    doubts.insert(due.isPresent()
        ? EvaluationDoubt.underReview(identity, scope, evidence, new EvaluationDoubt.Timing(now, due.get()))
        : EvaluationDoubt.notHeld(identity, scope, evidence, now));
    return due;
  }

  /** Reglas que el árbitro puede citar: el criterio y las anclas de cada
   * dimensión de la rúbrica (aplican a su dimensión) y cada skill del curso
   * (aplica a todas).
   * @param dimensions dimensiones efectivas de la rúbrica
   * @param skillInstructions instrucciones de las skills activas del curso
   * @return las reglas, con identificadores estables */
  static List<ArbiterRule> rulesOf(List<EffectiveRubricResolver.EffectiveDimension> dimensions,
      List<String> skillInstructions) {
    List<ArbiterRule> rules = new ArrayList<>();
    for (var dimension : dimensions) {
      String key = dimension.key().toLowerCase(Locale.ROOT);
      String anchors = dimension.anchors() != null && !dimension.anchors().absent()
          ? " Anclas: " + dimension.anchors() : "";
      if (dimension.criterion() != null && !dimension.criterion().isBlank()) {
        rules.add(new ArbiterRule(RUBRIC_RULE + key, key, dimension.criterion() + anchors));
      }
    }
    for (int i = 0; i < skillInstructions.size(); i++) {
      if (!skillInstructions.get(i).isBlank()) {
        rules.add(new ArbiterRule(SKILL_RULE + (i + 1), null, skillInstructions.get(i)));
      }
    }
    return List.copyOf(rules);
  }
}
