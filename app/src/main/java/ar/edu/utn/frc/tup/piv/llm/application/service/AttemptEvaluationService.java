package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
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
  /** Tipo de evento publicado cuando la evaluación se difiere para reintentar
   * más tarde. */
  public static final String SCORE_DEFERRED = "SCORE_DEFERRED";
  /** Tipo de evento publicado cuando el intento no tiene evidencia que evaluar:
   * resultado terminal sin nota, sin reintentos. */
  public static final String SCORE_NOT_EVALUATED = "SCORE_NOT_EVALUATED";
  /** Versión de las reglas del evaluador de producción: formato con
   * justificación por dimensión y confianza (US #4423). Subirla cuando
   * cambien esas reglas. */
  public static final String POLICY_VERSION = "evaluator-v2";
  /** Motivo de diferimiento: la rúbrica configurada no es válida. */
  static final String RUBRIC_UNAVAILABLE = "RUBRIC_UNAVAILABLE";
  /** Motivo de diferimiento: la respuesta del modelo no se pudo interpretar como
   * score válido. */
  static final String INVALID_MODEL_RESPONSE = "INVALID_MODEL_RESPONSE";
  /** Motivo de diferimiento: el modelo evaluador no estuvo disponible. */
  static final String MODEL_UNAVAILABLE = "MODEL_UNAVAILABLE";
  /** Logger para los diferimientos de evaluación. */
  private static final Logger LOG = LoggerFactory.getLogger(AttemptEvaluationService.class);

  /** Repositorio de rúbricas, de donde se toman pesos y prompts de la versión
   * configurada. */
  private final EffectiveRubricConfigurationPort rubrics;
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
  /** Tiempo sugerido de reintento informado en `SCORE_DEFERRED`. */
  private final Duration retryAfter;
  /** Publica el resultado y mantiene la cola diferida y los incidentes. */
  private final EvaluationOutcomeRecorder outcomes;
  /** Si se evalúa con rúbricas modulares (apagado hasta el OK de Tema 05). */
  private final boolean modularRubricsEnabled;
  /** Rechaza respuestas cuya justificación filtra la rúbrica o el prompt. */
  private final EvaluatorOutputGuard outputGuard;
  /** Cierra sin nota lo que no tiene evidencia y descarta lo ya resuelto. */
  private final AttemptEvidenceGate evidence;
  /** Directivas de las skills activas del curso (US #7638). */
  private final EvaluatorSkillDirectives skillDirectives;
  /** Rúbrica de la calibración vigente; null si no se configuró. */
  private final CalibratedRubricPort calibratedRubrics;
  /** Rúbrica calibrada del desafío o del curso; si no hay, la configurada. */
  private final EvaluationRubricChoice rubricChoice;
  /** Instrucciones docentes; solo si la calibración vigente las usó. */
  private final EvaluatorTeacherPrompt teacherPrompts;
  /** Claims durables; null solo en fixtures históricos. */
  private final EvaluationExecution execution;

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
    /** El curso es sin IA: no hay nota, evento ni cola; se confirma sin efectos. */
    SKIPPED_NO_AI
  }

  /** Lo que necesitamos de `ATTEMPT_CLOSED`; la transcripción viaja sin truncar.
   * @param attemptId id del intento cerrado a evaluar
   * @param courseCohortId curso/cohorte al que pertenece el intento
   * @param learnerId id del alumno que hizo el intento
   * @param challengeId id del desafío del intento
   * @param transcript transcripción completa del intento, tal cual llegó */
  public record ClosedAttempt(
      UUID attemptId, UUID courseCohortId, UUID learnerId, UUID challengeId,
      JsonNode transcript) { }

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

  /** @param rubricVersionId versión de rúbrica aplicada
   * @param rubricKind clase de rúbrica aplicada (DEFAULT o MODULAR)
   * @param score puntaje resultante
   * @param dimensions puntajes por dimensión
   * @param justifications justificación breve por dimensión (US #4423)
   * @param evaluator proveedor y modelo evaluadores */
  public record ScoreDetails(
      UUID rubricVersionId,
      RubricKind rubricKind,
      int score,
      Map<String, Integer> dimensions,
      Map<String, String> justifications,
      EvaluatorInfo evaluator) { }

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
  }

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
   * @param modularRubricsEnabled si se evalúa con rúbricas modulares; apagado,
   *     una rúbrica modular se difiere y el evento conserva las 5 claves
   * @param minLeakChars caracteres seguidos de la rúbrica que cuentan como fuga */
  public record EvaluationConfig(
      UUID rubricVersionId,
      Duration timeout,
      Duration retryAfter,
      boolean modularRubricsEnabled,
      int minLeakChars) { }

  /** De dónde sale el prompt de sistema del evaluador.
   * @param rubrics repositorio de rúbricas
   * @param skills directivas de las skills activas del curso
   * @param calibrated rúbrica de la calibración vigente; null, la configurada
   * @param teacherPrompts prompt detallado aprobado; null no lo agrega */
  public record PromptSources(
      EffectiveRubricConfigurationPort rubrics,
      EvaluatorSkillDirectives skills,
      CalibratedRubricPort calibrated,
      ApprovedEvaluatorPromptPort teacherPrompts) {

    /** Fuentes sin prompt detallado del docente.
     * @param rubricsParam repositorio de rúbricas
     * @param skillsParam directivas de las skills activas del curso
     * @param calibratedParam rúbrica de la calibración vigente, o null */
    public PromptSources(
        EffectiveRubricConfigurationPort rubricsParam,
        EvaluatorSkillDirectives skillsParam,
        CalibratedRubricPort calibratedParam) {
      this(rubricsParam, skillsParam, calibratedParam, null);
    }

    /** Fuentes sin selección por calibración.
     * @param rubricsParam repositorio de rúbricas
     * @param skillsParam directivas de las skills activas del curso */
    public PromptSources(
        EffectiveRubricConfigurationPort rubricsParam, EvaluatorSkillDirectives skillsParam) {
      this(rubricsParam, skillsParam, null, null);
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
    this.rubrics = sources.rubrics();
    this.skillDirectives = sources.skills();
    this.calibratedRubrics = sources.calibrated();
    this.rubricChoice = new EvaluationRubricChoice(sources.rubrics());
    this.teacherPrompts = new EvaluatorTeacherPrompt(sources.teacherPrompts());
    this.execution = executionParam;
    this.models = modelsParam;
    this.published = publishedParam;
    this.mapper = mapperParam;
    this.rubricVersionId = config.rubricVersionId();
    this.timeout = config.timeout();
    this.retryAfter = config.retryAfter();
    this.outcomes = outcomesParam;
    this.modularRubricsEnabled = config.modularRubricsEnabled();
    this.outputGuard = new EvaluatorOutputGuard(config.minLeakChars(), outcomesParam);
    this.evidence = new AttemptEvidenceGate(publishedParam, outcomesParam);
  }

  /** Evalúa un intento cerrado y publica `SCORE_CALCULATED`, `SCORE_DEFERRED`
   * o, sin evidencia, `SCORE_NOT_EVALUATED`. Reclama y finaliza en transacciones
   * cortas con fencing; la invocación al proveedor no hereda una transacción.
   * @param attempt intento cerrado a evaluar
   * @return {@code COMPLETED}, {@code DEFERRED}, {@code NOT_EVALUATED} o, sin IA,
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
    var screened = EvaluatorTranscriptScreen.screen(attempt.transcript());
    outcomes.recordTranscriptScreen(attempt.attemptId(), screened);
    write(() -> outcomes.recordReviewFlag(attempt, screened));
    // Curso sin dato o bolsa gastada: no se invoca al modelo y no es una caída.
    return outcomes.unlessCourseWaits(
        attempt, engine, () -> score(attempt, admission.usable(), start), this::write);
  }

  /** Reintenta un intento diferido: {@link #evaluate} sin repetir la constancia
   * del saneado, y con la calibración del desafío revalidada una vez resuelto el
   * intento, ya con su candado tomado.
   * @param attempt intento diferido a reintentar
   * @return {@code COMPLETED}, {@code DEFERRED}, {@code NOT_EVALUATED},
   *     {@code CALIBRATION_PENDING} o {@code SKIPPED_NO_AI} */
  public EvaluationOutcome retry(ClosedAttempt attempt) {
    Instant start = Instant.now();
    // Un curso que pasó a sin IA mientras el intento esperaba ya no responde.
    EvaluationEngine engine = outcomes.engineFor(attempt);
    var admission = atomic(() -> evidence.resolve(attempt, engine));
    if (admission.closed()) {
      return admission.closedAs();
    }
    // Sin la calibración vigente no se invoca al modelo. Va después del candado
    // y
    // de la comprobación de "ya resuelto": no se encola lo que otro ya
    // resolvió.
    if (atomic(() -> outcomes.deferToCalibration(attempt))) {
      return EvaluationOutcome.CALIBRATION_PENDING;
    }
    // La marca de revisión se vuelve a guardar: si la primera pasada se deshizo
    // por un error inesperado, se había perdido.
    write(() -> outcomes.recordReviewFlag(attempt, EvaluatorTranscriptScreen.screen(attempt.transcript())));
    // Curso sin dato o bolsa gastada: no se invoca al modelo y no es una caída.
    return outcomes.unlessCourseWaits(
        attempt, engine, () -> score(attempt, admission.usable(), start), this::write);
  }

  private EvaluationOutcome score(ClosedAttempt attempt, JsonNode usable, Instant start) {
    try {
      var choice =
          rubricChoice.choose(attempt, calibratedRubrics, rubricVersionId, modularRubricsEnabled);
      UUID versionId = choice.version();
      EffectiveRubric effectiveRubric;
      String teacherPrompt;
      try {
        effectiveRubric = resolveEffectiveRubric(versionId);
        teacherPrompt = rubricChoice.teacherPrompt(attempt, calibratedRubrics, choice, teacherPrompts);
      } catch (RuntimeException e) {
        throw new Deferral(RUBRIC_UNAVAILABLE, "la rúbrica " + versionId + " no define dimensiones válidas: " + e.getMessage(), e);
      }
      // Las instrucciones docentes van como en calibración, antes de las skills,
      // solo si esa calibración las usó; si no, el prompt queda igual.
      var directives = skillDirectives.resolve(attempt.courseCohortId());
      var rubric =
          ExplainedEvaluatorPrompt.render(
              effectiveRubric.dimensions(),
              ExplainedEvaluatorPrompt.teacherSection(teacherPrompt) + directives.section());
      var result = invokeModel(attempt, rubric, usable);
      var evaluation =
          evaluationFrom(
              result,
              rubric,
              effectiveRubric,
              EvaluatorTeacherPrompt.sensitive(teacherPrompt, directives.instructions()));
      write(() -> publishScore(attempt, evaluation, effectiveRubric, start));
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

  /** Deja el intento en la cola de reintentos tras un error inesperado al
   * evaluarlo. No publica `SCORE_DEFERRED`: el contrato no prevé ese motivo.
   * @param attempt intento que no se pudo evaluar */
  public void deferAfterUnexpectedFailure(ClosedAttempt attempt) {
    write(() -> outcomes.recordUnexpectedFailure(attempt, Instant.now().plus(retryAfter)));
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

  private EffectiveRubric resolveEffectiveRubric(UUID versionId) {
    String kindStr = rubrics.rubricKindOf(versionId);
    RubricKind kind = RubricKind.MODULAR_CUSTOM.name().equalsIgnoreCase(kindStr)
        ? RubricKind.MODULAR_CUSTOM
        : RubricKind.DEFAULT_INSTITUTIONAL;
    if (kind == RubricKind.MODULAR_CUSTOM && !modularRubricsEnabled) {
      // Hasta que Tema 05 acepte `dimensions` como mapa libre, el evento no
      // sale
      // con claves que su schema no espera: el intento se difiere.
      throw new IllegalStateException(
          "las rúbricas modulares están deshabilitadas (llm.evaluation.modular-rubrics.enabled)");
    }
    var rawDimensions = rubrics.effectiveDimensions(versionId);
    if (rawDimensions == null || rawDimensions.isEmpty()) {
      var institutional = rubrics.weightsAndPrompts(versionId);
      if (institutional != null && !institutional.isEmpty()) {
        rawDimensions = institutional.stream()
            .map(d -> new RubricDraftService.DimensionCustomInput(
                d.key().name().toLowerCase(Locale.ROOT),
                d.label(),
                d.criterion(),
                d.anchors(),
                d.weight()))
            .toList();
      }
    }
    if (rawDimensions == null || rawDimensions.isEmpty()) {
      throw new IllegalArgumentException("La rúbrica no define dimensiones");
    }
    var dimensions = rawDimensions.stream()
        .map(d -> new EffectiveRubricResolver.EffectiveDimension(
            d.key(),
            d.label(),
            d.criterion(),
            d.anchors(),
            d.weight(),
            kind == RubricKind.MODULAR_CUSTOM
                ? EffectiveRubricResolver.EffectiveDimension.Origin.OVERLAY
                : EffectiveRubricResolver.EffectiveDimension.Origin.INSTITUTIONAL))
        .toList();
    return new EffectiveRubric(versionId, kind, dimensions);
  }

  private ModelInvocationResult invokeModel(
      ClosedAttempt attempt, EvaluatorPrompt.Rendered rubric, JsonNode usable) {
    // Al proveedor va solo la transcripción saneada y sin las preguntas que no
    // tuvieron ayuda; la guardada sigue siendo la original. Se sanea en cada
    // intento, reintentos incluidos; la constancia y las señales las registra
    // evaluate() una sola vez por intento.
    var screened = EvaluatorTranscriptScreen.screen(usable);
    var userPrompt = EvaluatorPrompt.userPrompt(AssistedTranscriptProfile.of(usable).asContext(),
        screened.sanitized());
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

  private void publishScore(
      ClosedAttempt attempt, ModelEvaluation evaluation, EffectiveRubric rubric, Instant start) {
    ModelInvocationResult result = evaluation.result();
    AttemptScore score = evaluation.score();
    // Se persiste antes de encolar: si la persistencia difiere el intento, el
    // outbox no debe quedar con un SCORE_CALCULATED y un SCORE_DEFERRED a la
    // vez.
    if (!persistPublishedEvaluation(attempt, evaluation, rubric)) {
      // Otro consumidor guardó la evaluación entre el chequeo inicial y el
      // insert.
      LOG.warn("Intento {} ya fue evaluado en paralelo, suprimiendo evento duplicado", attempt.attemptId());
      outcomes.recordAlreadyScored(attempt.attemptId());
      return;
    }
    Map<String, Integer> dimensions = new LinkedHashMap<>();
    for (Map.Entry<String, Integer> entry : score.dimensions().entrySet()) {
      dimensions.put(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue());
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
                new EvaluatorInfo(result.provider(), result.model()))),
        start);
    LOG.info(
        "Intento {} evaluado [score={}, proveedor={}, rubricKind={}]",
        attempt.attemptId(),
        score.overall(),
        result.provider(),
        rubric.rubricKind());
  }

  private boolean persistPublishedEvaluation(
      ClosedAttempt attempt, ModelEvaluation evaluation, EffectiveRubric rubric) {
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
            POLICY_VERSION),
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

    return published.publish(row, explanation).isPresent();
  }

  /** @param result respuesta del modelo
   * @param explained puntajes, justificaciones y confianza leídos
   * @param score puntaje agregado con los pesos de la rúbrica
   * @param systemPrompt prompt de sistema efectivo enviado al modelo */
  private record ModelEvaluation(
      ModelInvocationResult result,
      ExplainedEvaluatorPrompt.ExplainedScores explained,
      AttemptScore score,
      String systemPrompt) { }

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
