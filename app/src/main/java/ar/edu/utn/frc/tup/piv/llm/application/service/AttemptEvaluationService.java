package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.TeamEvaluationException;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.TeamResult;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationAttemptData;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationDimensionData;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationTrace;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationVersionData;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ApprovedEvaluatorPromptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AttemptEvaluationPublicationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorTranscriptBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.AttemptScore;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationEngine;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

/** Evalúa un intento cerrado (`ATTEMPT_CLOSED`, Tema 05) con EVALUATOR y
 * publica `SCORE_CALCULATED`, `SCORE_DEFERRED` o `SCORE_NOT_EVALUATED`. La
 * rúbrica sale de config o, si hay {@link CalibratedRubricPort}, de la
 * calibración vigente; sin ella, de config. No hereda una transacción del
 * consumidor (encola en el outbox).
 * @see AttemptEvidenceGate */
@Service
public class AttemptEvaluationService {
  /** Tipo de evento publicado cuando el intento se evaluó con éxito. */
  public static final String SCORE_CALCULATED = "SCORE_CALCULATED";
  /** Tipo de evento publicado cuando la nota queda retenida en revisión. */
  public static final String SCORE_UNDER_REVIEW = "SCORE_UNDER_REVIEW";
  /** Tipo de evento publicado cuando la evaluación se difiere para reintentar
   * más tarde. */
  public static final String SCORE_DEFERRED = "SCORE_DEFERRED";
  /** Tipo de evento publicado cuando el intento no tiene evidencia que evaluar:
   * resultado terminal sin nota, sin reintentos. */
  public static final String SCORE_NOT_EVALUATED = "SCORE_NOT_EVALUATED";
  /** Versión de las reglas del evaluador de producción: formato con
   * justificación por dimensión y confianza (US #4423). Subirla cuando
   * cambien esas reglas. */
  public static final String POLICY_VERSION = "evaluator-v3";
  /** Motivo de diferimiento: la rúbrica configurada no es válida. */
  static final String RUBRIC_UNAVAILABLE = "RUBRIC_UNAVAILABLE";
  /** Motivo de diferimiento: la respuesta del modelo no se pudo interpretar
   * como score válido. */
  static final String INVALID_MODEL_RESPONSE = "INVALID_MODEL_RESPONSE";
  /** Motivo de diferimiento: el modelo evaluador no estuvo disponible. */
  static final String MODEL_UNAVAILABLE = "MODEL_UNAVAILABLE";
  /** Logger para los diferimientos de evaluación. */
  private static final Logger LOG = LoggerFactory.getLogger(AttemptEvaluationService.class);

  /** Repositorio de rúbricas, de donde se toman pesos y prompts de la versión
   * configurada. */
  private final EffectiveRubricLoader rubricLoader;
  /** Invocación al modelo evaluador, vía AI Gateway. */
  private final ModelInvocationService models;
  /** Mapper Jackson usado para leer la respuesta del evaluador y armar el
   * prompt. */
  private final ObjectMapper mapper;
  /** Repositorio de persistencia. */
  private final AttemptEvaluationPublicationPort published;
  /** Versión de rúbrica configurada a usar (fixture provisorio, ver clase). */
  private final UUID rubricVersionId;
  /** Timeout aplicado a la invocación del modelo evaluador. */
  private final Duration timeout;
  /** Tope de caracteres de la transcripción que va al modelo. */
  private final int transcriptMaxChars;
  /** Tiempo sugerido de reintento informado en `SCORE_DEFERRED`. */
  private final Duration retryAfter;
  /** Publica el resultado y mantiene la cola diferida y los incidentes. */
  private final EvaluationOutcomeRecorder outcomes;
  /** Rechaza respuestas cuya justificación filtra la rúbrica o el prompt. */
  private final EvaluatorOutputGuard outputGuard;
  /** Cierra sin nota lo que no tiene evidencia y descarta lo ya resuelto. */
  private final AttemptEvidenceGate evidence;
  /** Directivas de las skills activas del curso (US #7638). */
  private final EvaluatorSkillDirectives skillDirectives;
  /** Rúbrica de la calibración vigente del desafío o del curso. */
  private final CalibratedRubricPort calibratedRubrics;
  /** Rúbrica calibrada del desafío o del curso; si no hay, la configurada. */
  private final EvaluationRubricChoice rubricChoice;
  /** Instrucciones docentes; solo si la calibración vigente las usó. */
  private final EvaluatorTeacherPrompt teacherPrompts;
  /** Claims durables; null solo en fixtures históricos. */
  private final EvaluationExecution execution;
  /** Equipo de evaluadores y retención de la nota dudosa; null solo en
   * fixtures históricos, que evalúan con una sola llamada como antes. */
  private EvaluationTeamFlow team;
  /** Guía base de la organización; nulo si no está disponible. */
  private BaseGuideService baseGuides;
  /** Evaluación con el equipo; null cuando no hay equipo. */
  private TeamScoring teamScoring;

  /** Resultado de intentar evaluar un intento; el worker de reintentos lo usa
   * para contar el reintento. */
  public enum EvaluationOutcome {
    /** El intento tiene su evaluación publicada. */
    COMPLETED,
    /** No se pudo evaluar ahora: se publicó `SCORE_DEFERRED`. */
    DEFERRED,
    /** No hay evidencia para evaluar: se publicó `SCORE_NOT_EVALUATED`. */
    NOT_EVALUATED,
    /** Su calibración dejó de ser válida: espera en la cola de calibración. */
    CALIBRATION_PENDING,
    /** La bolsa del curso se gastó: espera estacionado, sin publicar nada. */
    BUDGET_PENDING,
    /** La política de la organización corta el evaluador: espera retenida con
     * su causa y su plazo, sin publicar nada. */
    POLICY_PENDING,
    /** Cursos no informó si el curso usa IA: espera estacionado, sin modelo. */
    RULES_PENDING,
    /** El curso es sin IA: no hay nota, evento ni cola; se confirma sin
     * efectos. */
    SKIPPED_NO_AI
  }

  // Lo que necesitamos de `ATTEMPT_CLOSED`: intento, curso/cohorte, alumno,
  // desafío, transcripción íntegra tal cual llegó y el momento del cierre
  // (timestamp del evento; nulo si no se conoce, por ejemplo en un reintento).
  // `//` y no Javadoc: PMD CommentSize.
  public record ClosedAttempt(
      UUID attemptId, UUID courseCohortId, UUID learnerId, UUID challengeId,
      JsonNode transcript, Instant closedAt) {

    /** Intento sin momento de cierre conocido.
     * @param attemptIdParam id del intento cerrado a evaluar
     * @param courseCohortIdParam curso/cohorte al que pertenece el intento
     * @param learnerIdParam id del alumno que hizo el intento
     * @param challengeIdParam id del desafío del intento
     * @param transcriptParam transcripción completa del intento */
    public ClosedAttempt(UUID attemptIdParam, UUID courseCohortIdParam, UUID learnerIdParam,
        UUID challengeIdParam, JsonNode transcriptParam) {
      this(attemptIdParam, courseCohortIdParam, learnerIdParam, challengeIdParam, transcriptParam, null);
    }
  }

  /** @param provider proveedor que evaluó el intento
   * @param model modelo concreto usado para evaluar */
  public record EvaluatorInfo(String provider, String model) { }

  /** Identidad del intento evaluado.
   * @param attemptId intento evaluado
   * @param courseCohortId cohorte del intento
   * @param learnerId alumno evaluado */
  public record AttemptIdentity(
      UUID attemptId,
      UUID courseCohortId,
      UUID learnerId) { }

  // Versión y clase de rúbrica, puntaje, puntajes por dimensión, su
  // justificación breve (US #4423), proveedor y modelo evaluadores, y si la
  // nota salió sin calibración tras la espera de la compuerta (solo viaja si
  // es verdadero). `//` y no Javadoc: PMD CommentSize.
  public record ScoreDetails(
      UUID rubricVersionId,
      RubricKind rubricKind,
      int score,
      Map<String, Integer> dimensions,
      Map<String, String> justifications,
      EvaluatorInfo evaluator,
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
      boolean uncalibrated) { }

  /** Evento con el puntaje calculado de un intento.
   * @param identity identidad del intento
   * @param details resultado de la evaluación */
  public record ScoreCalculated(
      @JsonUnwrapped AttemptIdentity identity, @JsonUnwrapped ScoreDetails details) {

    /** @return intento evaluado */
    public UUID attemptId() {
      return identity.attemptId();
    }

    /** @return cohorte del intento */
    public UUID courseCohortId() {
      return identity.courseCohortId();
    }

    /** @return alumno evaluado */
    public UUID learnerId() {
      return identity.learnerId();
    }

    /** @return versión de rúbrica aplicada */
    public UUID rubricVersionId() {
      return details.rubricVersionId();
    }

    /** @return clase de rúbrica aplicada */
    public RubricKind rubricKind() {
      return details.rubricKind();
    }

    /** @return puntaje resultante */
    public int score() {
      return details.score();
    }

    /** @return puntajes por dimensión */
    public Map<String, Integer> dimensions() {
      return details.dimensions();
    }

    /** @return justificación breve por dimensión */
    public Map<String, String> justifications() {
      return details.justifications();
    }

    /** @return proveedor y modelo evaluadores */
    public EvaluatorInfo evaluator() {
      return details.evaluator();
    }

    /** @return si salió sin calibración tras vencer la espera */
    public boolean uncalibrated() {
      return details.uncalibrated();
    }
  }

  /** Evento con el aviso de que la nota del intento queda retenida en revisión.
   * @param attemptId intento retenido, también la clave del mensaje
   * @param courseCohortId curso/cohorte del intento
   * @param learnerId alumno que hizo el intento
   * @param challengeId desafío del intento, o nulo si el evento no lo traía
   * @param reviewDueAt hasta cuándo se retiene, ISO-8601 en UTC con Z */
  public record ScoreUnderReview(
      UUID attemptId, UUID courseCohortId, UUID learnerId,
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
      UUID challengeId, String reviewDueAt) { }

  /** @param attemptId intento cuya evaluación se difiere
   * @param courseCohortId curso/cohorte del intento
   * @param learnerId alumno que hizo el intento
   * @param reason motivo del diferimiento (ver constantes `*_UNAVAILABLE`)
   * @param retryFrom momento sugerido para reintentar */
  public record ScoreDeferred(
      UUID attemptId,
      UUID courseCohortId,
      UUID learnerId,
      String reason,
      String retryFrom) { }

  /** @param attemptId intento que cerró sin nota
   * @param courseCohortId curso/cohorte del intento
   * @param learnerId alumno que hizo el intento
   * @param reason {@code NO_CHAT} o {@code NO_USABLE_TUTOR_RESPONSE} */
  public record ScoreNotEvaluated(
      UUID attemptId,
      UUID courseCohortId,
      UUID learnerId,
      String reason) { }

  /** @param rubricVersionId versión de rúbrica configurada a usar
   * @param timeout timeout de invocación al modelo evaluador
   * @param retryAfter tiempo sugerido de reintento en `SCORE_DEFERRED`
   * @param minLeakChars caracteres seguidos de la rúbrica que cuentan como fuga
   * @param transcriptMaxChars tope de la transcripción que se le manda al modelo
   */
  public record EvaluationConfig(
      UUID rubricVersionId,
      Duration timeout,
      Duration retryAfter,
      int minLeakChars,
      int transcriptMaxChars) {
    /** Configuración con el tope de transcripción por defecto.
     * @param versionId versión de rúbrica configurada a usar
     * @param modelTimeout timeout de invocación al modelo evaluador
     * @param retryDelay tiempo sugerido de reintento
     * @param leakChars caracteres seguidos de la rúbrica que cuentan como fuga */
    public EvaluationConfig(UUID versionId, Duration modelTimeout, Duration retryDelay, int leakChars) {
      this(versionId, modelTimeout, retryDelay, leakChars, EvaluatorTranscriptBudget.DEFAULT_MAX_CHARS);
    }
  }

  /** De dónde sale el prompt de sistema del evaluador.
   * @param rubrics repositorio de rúbricas
   * @param skills directivas de las skills activas del curso
   * @param calibrated rúbrica de la calibración vigente
   * @param teacherPrompts prompt detallado aprobado; null no lo agrega */
  public record PromptSources(
      EffectiveRubricConfigurationPort rubrics,
      EvaluatorSkillDirectives skills,
      CalibratedRubricPort calibrated,
      ApprovedEvaluatorPromptPort teacherPrompts) {

    /** Fuentes sin prompt detallado del docente.
     * @param rubricsParam repositorio de rúbricas
     * @param skillsParam directivas de las skills activas del curso
     * @param calibratedParam rúbrica de la calibración vigente */
    public PromptSources(
        EffectiveRubricConfigurationPort rubricsParam,
        EvaluatorSkillDirectives skillsParam,
        CalibratedRubricPort calibratedParam) {
      this(rubricsParam, skillsParam, calibratedParam, null);
    }
  }

  /** @param sources rúbricas y directivas de skills del prompt
   * @param modelsParam invocación al modelo evaluador
   * @param publishedParam evaluaciones publicadas, append-only
   * @param mapperParam mapper Jackson para prompt/respuesta
   * @param config versión de rúbrica, timeout y tiempo de reintento
   * @param outcomesParam publicación del resultado, cola e incidentes */
  public AttemptEvaluationService(
      PromptSources sources,
      ModelInvocationService modelsParam,
      AttemptEvaluationPublicationPort publishedParam,
      ObjectMapper mapperParam,
      EvaluationConfig config,
      EvaluationOutcomeRecorder outcomesParam) {
    this(sources, modelsParam, publishedParam, mapperParam, config, outcomesParam, null);
  }

  @Autowired
  AttemptEvaluationService(PromptSources sources, ModelInvocationService modelsParam,
      AttemptEvaluationPublicationPort publishedParam, ObjectMapper mapperParam, EvaluationConfig config,
      EvaluationOutcomeRecorder outcomesParam, EvaluationExecution executionParam) {
    this.rubricLoader = new EffectiveRubricLoader(sources.rubrics());
    this.skillDirectives = sources.skills();
    this.calibratedRubrics = sources.calibrated();
    this.rubricChoice = new EvaluationRubricChoice();
    this.teacherPrompts = new EvaluatorTeacherPrompt(sources.teacherPrompts());
    this.execution = executionParam;
    this.models = modelsParam;
    this.published = publishedParam;
    this.mapper = mapperParam;
    this.rubricVersionId = config.rubricVersionId();
    this.timeout = config.timeout();
    this.transcriptMaxChars = config.transcriptMaxChars();
    this.retryAfter = config.retryAfter();
    this.outcomes = outcomesParam;
    this.outputGuard = new EvaluatorOutputGuard(config.minLeakChars(), outcomesParam);
    this.evidence = new AttemptEvidenceGate(publishedParam, outcomesParam);
  }

  /** @param guidesParam guía base de la organización y de cada calibración */
  @Autowired(required = false)
  void setBaseGuides(BaseGuideService guidesParam) {
    this.baseGuides = guidesParam;
  }

  // La guía base de la calibración que gobierna; sin calibración, la vigente de
  // la organización.
  private String baseGuideSection(UUID governingRunId) {
    return baseGuides == null ? "" : baseGuides.forEvaluation(governingRunId).section();
  }

  /** @param teamParam equipo de evaluadores (A escalonado, B y árbitro) y
   *     retención de la nota dudosa */
  @Autowired(required = false)
  void setTeam(EvaluationTeamFlow teamParam) {
    this.team = teamParam;
    this.teamScoring = new TeamScoring(teamParam, rubricChoice, outputGuard, timeout, transcriptMaxChars);
  }

  /** Evalúa un intento cerrado y publica `SCORE_CALCULATED`, `SCORE_DEFERRED`
   * o `SCORE_NOT_EVALUATED`. Reclama y finaliza en transacciones cortas;
   * la llamada al proveedor no hereda transacción.
   * @param attempt intento cerrado a evaluar
   * @return {@code COMPLETED}, {@code DEFERRED}, {@code NOT_EVALUATED} o
   *     {@code SKIPPED_NO_AI} */
  public EvaluationOutcome evaluate(ClosedAttempt attempt) {
    return execution == null ? evaluateClaimed(attempt)
        : execution.initial(attempt, () -> evaluateClaimed(attempt),
            () -> outcomes.recordUnexpectedFailure(attempt, Instant.now().plus(retryAfter)));
  }

  private EvaluationOutcome evaluateClaimed(ClosedAttempt attempt) {
    Instant start = Instant.now();
    // El motor se elige antes de la evidencia: un curso sin IA cierra ahí, sin
    // SCORE_NOT_EVALUATED ni saneado (que guardaría la marca de revisión).
    EvaluationEngine engine = outcomes.engineFor(attempt);
    var admission = atomic(() -> evidence.resolve(attempt, engine));
    if (admission.closed()) {
      return admission.closedAs();
    }
    // La constancia del saneado va antes de todo lo que puede diferir (rúbrica
    // o
    // modelo): los reintentos no la repiten, así que no puede depender de
    // ellos.
    var screened = EvaluatorTranscriptScreen.screen(attempt.transcript(), transcriptMaxChars);
    outcomes.recordTranscriptScreen(attempt.attemptId(), screened);
    write(() -> outcomes.recordReviewFlag(attempt, screened));
    // Curso sin dato o bolsa gastada: no se invoca al modelo y no es una caída.
    return outcomes.unlessCourseWaits(
        attempt, engine, () -> score(attempt, admission.usable(), start), this::write);
  }

  /** Reintenta un intento diferido: {@link #evaluate} sin repetir la constancia
   * del saneado.
   * @param attempt intento diferido a reintentar
   * @return {@code COMPLETED}, {@code DEFERRED}, {@code NOT_EVALUATED},
   *     {@code CALIBRATION_PENDING} (compuerta de calibración) o {@code SKIPPED_NO_AI} */
  public EvaluationOutcome retry(ClosedAttempt attempt) {
    Instant start = Instant.now();
    // Un curso que pasó a sin IA mientras el intento esperaba ya no responde.
    EvaluationEngine engine = outcomes.engineFor(attempt);
    var admission = atomic(() -> evidence.resolve(attempt, engine));
    if (admission.closed()) {
      return admission.closedAs();
    }
    // La marca de revisión se vuelve a guardar: si la primera pasada se deshizo
    // por un error inesperado, se había perdido.
    write(() -> outcomes.recordReviewFlag(attempt, EvaluatorTranscriptScreen.screen(attempt.transcript(), transcriptMaxChars)));
    // Curso sin dato o bolsa gastada: no se invoca al modelo y no es una caída.
    return outcomes.unlessCourseWaits(
        attempt, engine, () -> score(attempt, admission.usable(), start), this::write);
  }

  private EvaluationOutcome score(ClosedAttempt attempt, JsonNode usable, Instant start) {
    try {
      var choice = rubricChoice.choose(attempt, calibratedRubrics, rubricVersionId);
      UUID versionId = choice.version();
      EffectiveRubric effectiveRubric;
      String teacherPrompt;
      try {
        effectiveRubric = rubricLoader.load(versionId);
        teacherPrompt = rubricChoice.teacherPrompt(choice, teacherPrompts);
      } catch (RuntimeException e) {
        throw new Deferral(RUBRIC_UNAVAILABLE, "la rúbrica " + versionId + " no define dimensiones válidas: " + e.getMessage(), e);
      }
      // Las instrucciones docentes van como en calibración, antes de las skills,
      // solo si esa calibración las usó; si no, el prompt queda igual.
      var directives = skillDirectives.resolve(attempt.courseCohortId(), attempt.challengeId());
      var sensitive = EvaluatorTeacherPrompt.sensitive(teacherPrompt, directives.instructions());
      var evaluation = team == null
          ? singleCall(attempt, usable, effectiveRubric, teacherPrompt, directives, sensitive, choice.runId())
          : withTeam(attempt, usable,
              new TeamScoring.Inputs(choice, effectiveRubric, teacherPrompt, directives, sensitive));
      // El congelado va en la misma escritura que la nota: el primer intento
      // calificado es el que llegó a publicarla.
      write(() -> {
        if (publishScore(attempt, evaluation, effectiveRubric, start, choice.runId(),
            outcomes.evaluatedUncalibrated(choice.calibrated()))) {
          CalibrationFreeze.of(calibratedRubrics).onFirstGradedAttempt(attempt, choice);
        }
      });
      return EvaluationOutcome.COMPLETED;
    } catch (Deferral deferral) {
      LOG.warn("Intento {} diferido [reason={}]{}", attempt.attemptId(), deferral.reason,
          EvaluatorOutputGuard.safeDiagnostic(deferral.getCause()));
      // El detalle crudo puede traer datos internos; solo se registra metadata
      // segura.
      write(() -> outcomes.recordDeferred(attempt, deferral.reason, Instant.now().plus(retryAfter)));
      return EvaluationOutcome.DEFERRED;
    }
  }

  private <T> T atomic(Supplier<T> work) {
    return EvaluationExecution.atomicOrDirect(execution, work);
  }

  private void write(Runnable work) {
    atomic(() -> {
      work.run();
      return null;
    });
  }

  // El evaluador de siempre: una sola llamada, sin equipo ni retención.
  private ModelEvaluation singleCall(ClosedAttempt attempt, JsonNode usable, EffectiveRubric effectiveRubric,
      String teacherPrompt, EvaluatorSkillDirectives.Resolved directives, List<String> sensitive,
      UUID choiceRunId) {
    // La guía base va siempre y primero: el piso manda sobre lo del docente.
    var rubric =
        ExplainedEvaluatorPrompt.render(
            effectiveRubric.dimensions(),
            baseGuideSection(choiceRunId) + ExplainedEvaluatorPrompt.teacherSection(teacherPrompt)
                + directives.section());
    var result = invokeModel(attempt, rubric, usable);
    return evaluationFrom(result, rubric, effectiveRubric, sensitive);
  }

  // A (escalonado, con el perfil de la calibración), B en paralelo y el árbitro
  // donde difieren: todos con el mismo prompt y las mismas skills.
  private ModelEvaluation withTeam(ClosedAttempt attempt, JsonNode usable, TeamScoring.Inputs inputs) {
    try {
      var scored = teamScoring.run(attempt, usable, inputs);
      return new ModelEvaluation(scored.result().model(), scored.explained(), scored.score(),
          scored.systemPrompt(), scored.result().doubt());
    } catch (TeamEvaluationException failed) {
      throw new Deferral(failed.kind() == TeamEvaluationException.Kind.INVALID_RESPONSE
          ? INVALID_MODEL_RESPONSE : MODEL_UNAVAILABLE, failed.getMessage(), failed);
    }
  }

  private ModelInvocationResult invokeModel(
      ClosedAttempt attempt, EvaluatorPrompt.Rendered rubric, JsonNode usable) {
    // Al proveedor va solo la transcripción saneada y sin las preguntas que no
    // tuvieron ayuda; la guardada sigue siendo la original. Se sanea en cada
    // intento, reintentos incluidos; la constancia y las señales las registra
    // evaluate() una sola vez por intento.
    var screened = EvaluatorTranscriptScreen.screen(usable);
    var userPrompt = EvaluatorPrompt.userPrompt(AssistedTranscriptProfile.of(usable).asContext(),
        screened.sanitized(), transcriptMaxChars);
    var expectedKeys = rubric.keys().stream().toList();
    try {
      // A schema failure is asked again once right away: the model is not
      // deterministic and deferring costs the learner the whole retryAfter.
      return ResponseRetry.once(
          () -> AiCallScope.with(
              new AiCallAttribution(
                  AiCallDomain.EVALUATOR, attempt.courseCohortId(), attempt.learnerId()),
              () ->
                  models.invoke(
                      ModelFunction.EVALUATOR,
                      rubric.systemPrompt(),
                      userPrompt,
                      timeout,
                      expectedKeys)),
          ResponseRetry::isSchemaFailure,
          failure -> ResponseRetry.logRetry(LOG, attempt.attemptId(), failure));
    } catch (InvalidModelResponseException invalid) {
      throw new Deferral(INVALID_MODEL_RESPONSE, invalid.getMessage(), invalid);
    } catch (RuntimeException unavailable) {
      throw new Deferral(MODEL_UNAVAILABLE, unavailable.getMessage(), unavailable);
    }
  }

  private ModelEvaluation evaluationFrom(
      ModelInvocationResult result,
      EvaluatorPrompt.Rendered rubric,
      EffectiveRubric effective,
      List<String> skillInstructions) {
    try {
      var explained = ExplainedEvaluatorPrompt.parse(mapper.readTree(result.text()), rubric.keys());
      // Las justificaciones salen en el evento y las ve el alumno: si copian la
      // rúbrica, el prompt o las skills, la respuesta no se acepta y se
      // difiere.
      outputGuard.requireNoLeak(
          explained.justifications(), effective.dimensions(), skillInstructions);
      return new ModelEvaluation(
          result,
          explained,
          AttemptScore.of(explained.scores(), rubric.weights()),
          rubric.systemPrompt());
    } catch (Exception invalid) {
      throw new Deferral(
          INVALID_MODEL_RESPONSE,
          "la respuesta del evaluador no es aceptable: "
              + invalid.getMessage(),
          invalid);
    }
  }

  // Publica la nota y la encola; con duda la retiene (`SCORE_UNDER_REVIEW`).
  // `uncalibrated` marca la nota sin calibración tras la espera; false si
  // otro consumidor ya la había publicado. Sin Javadoc: PMD CommentSize.
  private boolean publishScore(
      ClosedAttempt attempt, ModelEvaluation evaluation, EffectiveRubric rubric, Instant start,
      UUID calibrationRunId, boolean uncalibrated) {
    ModelInvocationResult result = evaluation.result();
    AttemptScore score = evaluation.score();
    // Se persiste antes de encolar: si la persistencia difiere el intento, el
    // outbox no debe quedar con un SCORE_CALCULATED y un SCORE_DEFERRED a la
    // vez.
    Optional<UUID> evaluationId = persistPublishedEvaluation(attempt, evaluation, rubric, calibrationRunId);
    if (evaluationId.isEmpty()) {
      // Otro consumidor guardó la evaluación entre el chequeo inicial y el
      // insert.
      LOG.warn("Intento {} ya fue evaluado en paralelo, suprimiendo evento duplicado", attempt.attemptId());
      outcomes.recordAlreadyScored(attempt.attemptId());
      return false;
    }
    Map<String, Integer> dimensions = new LinkedHashMap<>();
    for (Map.Entry<String, Integer> entry : score.dimensions().entrySet()) {
      dimensions.put(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue());
    }
    Optional<Instant> reviewDueAt = evaluation.doubt() == null ? Optional.empty()
        : team.hold(attempt, new EvaluationTeamFlow.Held(evaluation.doubt(), evaluationId.get(), calibrationRunId),
            outcomes.deferredSince(attempt.attemptId()).orElse(null), start);
    if (reviewDueAt.isPresent()) {
      outcomes.recordUnderReview(
          new ScoreUnderReview(attempt.attemptId(), attempt.courseCohortId(), attempt.learnerId(),
              attempt.challengeId(), reviewDueAt.get().toString()),
          start);
      LOG.info("Intento {} con la nota retenida en revisión [vence={}, proveedor={}, rubricKind={}]",
          attempt.attemptId(), reviewDueAt.get(), result.provider(), rubric.rubricKind());
      return true;
    }
    outcomes.recordScored(
        new ScoreCalculated(
            new AttemptIdentity(attempt.attemptId(), attempt.courseCohortId(), attempt.learnerId()),
            new ScoreDetails(
                rubric.rubricVersionId(),
                rubric.rubricKind(),
                score.overall(),
                dimensions,
                EvaluationRubricChoice.orderedJustifications(evaluation.explained().justifications(), rubric),
                new EvaluatorInfo(result.provider(), result.model()),
                uncalibrated)),
        start);
    LOG.info(
        "Intento {} evaluado [score={}, proveedor={}, rubricKind={}]",
        attempt.attemptId(),
        score.overall(),
        result.provider(),
        rubric.rubricKind());
    return true;
  }

  private Optional<UUID> persistPublishedEvaluation(
      ClosedAttempt attempt, ModelEvaluation evaluation, EffectiveRubric rubric, UUID calibrationRunId) {
    ModelInvocationResult result = evaluation.result();
    AttemptScore score = evaluation.score();
    Map<String, Integer> scoresByKey = new LinkedHashMap<>();
    for (Map.Entry<String, Integer> entry : score.dimensions().entrySet()) {
      scoresByKey.put(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue());
    }

    List<EvaluationDimensionData> dimRows = new ArrayList<>();
    short displayOrder = 1;
    for (var dim : rubric.dimensions()) {
      Integer dimScore = scoresByKey.get(dim.key().toLowerCase(Locale.ROOT));
      if (dimScore == null) {
        throw new Deferral(INVALID_MODEL_RESPONSE, "Falta puntaje para " + dim.key());
      }
      dimRows.add(new EvaluationDimensionData(
          null, dim.key().toLowerCase(Locale.ROOT), dim.label(), dim.weight(), displayOrder++, dimScore));
    }

    String hash = EvaluatorTranscriptScreen.sha256(
        attempt.transcript() == null ? "" : attempt.transcript().toString());
    PublishedEvaluation row = new PublishedEvaluation(
        null,
        new EvaluationAttemptData(
            attempt.attemptId(), attempt.courseCohortId(), attempt.learnerId(), hash),
        new EvaluationVersionData(
            rubric.rubricVersionId(),
            rubric.rubricKind().name(),
            result.provider(),
            result.model(),
            EvaluatorTranscriptScreen.sha256(evaluation.systemPrompt()),
            POLICY_VERSION,
            calibrationRunId),
        score.overall(),
        Instant.now(),
        dimRows);
    var explanation =
        new EvaluationExplanation(
            evaluation.explained().confidence(),
            evaluation.systemPrompt(),
            EvaluationRubricChoice.orderedJustifications(evaluation.explained().justifications(), rubric),
            attempt.transcript() == null ? null : attempt.transcript().toString(),
            new EvaluationTrace(
                MDC.get(TraceContext.REQUEST_ID_MDC_KEY), MDC.get(TraceContext.TRACEPARENT_MDC_KEY)));

    return published.publish(row, explanation);
  }

  /** @param result respuesta del modelo
   * @param explained puntajes, justificaciones y confianza leídos
   * @param score puntaje agregado con los pesos de la rúbrica
   * @param systemPrompt prompt de sistema efectivo enviado al modelo
   * @param doubt la duda del equipo sobre la nota, o nulo si es firme */
  private record ModelEvaluation(
      ModelInvocationResult result,
      ExplainedEvaluatorPrompt.ExplainedScores explained,
      AttemptScore score,
      String systemPrompt,
      TeamResult.Doubt doubt) {
    /** Evaluación firme de una sola llamada.
     * @param resultParam respuesta del modelo
     * @param explainedParam puntajes, justificaciones y confianza leídos
     * @param scoreParam puntaje agregado
     * @param systemPromptParam prompt de sistema efectivo */
    ModelEvaluation(ModelInvocationResult resultParam, ExplainedEvaluatorPrompt.ExplainedScores explainedParam,
        AttemptScore scoreParam, String systemPromptParam) {
      this(resultParam, explainedParam, scoreParam, systemPromptParam, null);
    }
  }

  /** Motivo por el que el intento no se pudo evaluar ahora; se traduce en
   * `SCORE_DEFERRED`. */
  private static final class Deferral extends RuntimeException {
    /** Versión de serialización, fija porque la clase no persiste estado. */
    private static final long serialVersionUID = 1L;
    /** Código de motivo publicado en `SCORE_DEFERRED` (ver constantes
     * `*_UNAVAILABLE`). */
    private final String reason;

    Deferral(String reasonParam, String detail) {
      super(detail);
      this.reason = reasonParam;
    }

    Deferral(String reasonParam, String detail, Throwable cause) {
      super(detail, cause);
      this.reason = reasonParam;
    }
  }
}
