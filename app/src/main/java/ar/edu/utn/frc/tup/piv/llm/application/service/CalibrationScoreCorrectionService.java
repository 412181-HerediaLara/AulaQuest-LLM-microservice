package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationScoreCorrectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Corrige los puntajes de una corrida terminada sin volver a pagar todo.
 * Cada operación crea una corrida derivada ({@code parent_run_id}); si
 * cambian notas, clona el golden set sin expirar la calibración. Solo
 * llama al proveedor para los casos que hay que volver a evaluar.
 */
@Service
public class CalibrationScoreCorrectionService {
  /** Diferencia por dimensión que exige confirmación explícita. */
  public static final int CONFIRMATION_THRESHOLD = 20;
  /** Procedencia de una nota corregida por el docente. */
  static final String TEACHER = "TEACHER";
  /** Procedencia de una nota aceptada desde el modelo. */
  static final String MODEL_ACCEPTED = "MODEL_ACCEPTED";
  /** Estados terminales en los que se puede corregir una corrida. */
  private static final Set<String> TERMINAL_STATES = Set.of("PASSED", "FAILED");
  /** Única etapa que admite corrección: las corridas del curso. */
  private static final String COURSE_STAGE = "COURSE";

  /** Lecturas y escrituras de la corrida derivada. */
  private final CalibrationScoreCorrectionPort corrections;
  /** Clon, edición y publicación de versiones del golden set. */
  private final CourseGoldenSetService goldenSets;
  /** Auditoría de las operaciones. */
  private final AuditRecordPort audit;
  /** Serializador para las notas en JSON. */
  private final ObjectMapper json;
  /** Regla que decide la nota: un caso es inestable cuando ella lo declara
   * dudoso, no con otro umbral propio. */
  private final StagedScoringRule rule;

  /** @param correctionsParam puerto de corrección
   * @param goldenSetsParam servicio del golden set del curso
   * @param auditParam auditoría
   * @param jsonParam serializador JSON
   * @param repetitionPropertiesParam repeticiones y umbral de inestabilidad */
  public CalibrationScoreCorrectionService(CalibrationScoreCorrectionPort correctionsParam,
      CourseGoldenSetService goldenSetsParam, AuditRecordPort auditParam, ObjectMapper jsonParam,
      CalibrationRepetitionProperties repetitionPropertiesParam) {
    this(correctionsParam, goldenSetsParam, auditParam, jsonParam, repetitionPropertiesParam, null);
  }

  /** @param correctionsParam puerto de corrección
   * @param goldenSetsParam servicio del golden set del curso
   * @param auditParam auditoría
   * @param jsonParam serializador JSON
   * @param repetitionPropertiesParam repeticiones y umbral de inestabilidad
   * @param stagedParam regla escalonada configurada, o nulo para el modo fijo */
  @org.springframework.beans.factory.annotation.Autowired
  public CalibrationScoreCorrectionService(CalibrationScoreCorrectionPort correctionsParam,
      CourseGoldenSetService goldenSetsParam, AuditRecordPort auditParam, ObjectMapper jsonParam,
      CalibrationRepetitionProperties repetitionPropertiesParam,
      ar.edu.utn.frc.tup.piv.llm.application.parameter.StagedScoringProperties stagedParam) {
    this.corrections = correctionsParam;
    this.goldenSets = goldenSetsParam;
    this.audit = auditParam;
    this.json = jsonParam;
    this.rule = stagedParam == null
        ? StagedScoringRule.fixed(repetitionPropertiesParam.repetitions(),
            repetitionPropertiesParam.unstableSpread())
        : stagedParam.toRule(repetitionPropertiesParam.unstableSpread());
  }

  // Corrida derivada creada por una operación.
  // @param runId derivada @param parentRunId original
  // @param state estado inicial @param goldenSetVersionId versión del golden
  // @param casesToReevaluate casos que se evalúan con el proveedor
  // @param sinReferenciaHumanaIndependiente hay modelo
  public record Derived(UUID runId, UUID parentRunId, String state, UUID goldenSetVersionId,
      int casesToReevaluate, boolean sinReferenciaHumanaIndependiente) { }

  /** Diferencia de una nota respecto de la original.
   * @param caseOrder posición del caso
   * @param dimension dimensión
   * @param original nota original
   * @param proposed nota propuesta
   * @param difference diferencia absoluta */
  public record ScoreDifference(int caseOrder, String dimension, int original, int proposed, int difference) { }

  /** Se lanza cuando una nota cambia más de {@link #CONFIRMATION_THRESHOLD} puntos
   * y el pedido no trae {@code confirm=true}. */
  public static class ConfirmationRequiredException extends RuntimeException {
    /** Versión de serialización. */
    private static final long serialVersionUID = 1L;
    /** Diferencias que exigen confirmación. */
    private final transient List<ScoreDifference> differenceList;

    /** @param differencesParam diferencias que exigen confirmación */
    public ConfirmationRequiredException(List<ScoreDifference> differencesParam) {
      super("Hay notas que cambian más de " + CONFIRMATION_THRESHOLD + " puntos; confirmá el cambio");
      this.differenceList = List.copyOf(differencesParam);
    }

    /** @return diferencias que exigen confirmación */
    public List<ScoreDifference> differences() {
      return differenceList;
    }
  }

  /** Cambio pedido para un caso de la versión nueva.
   * @param order posición del caso
   * @param scores notas nuevas por dimensión
   * @param sources procedencia por dimensión */
  record CaseChange(int order, Map<String, Integer> scores, Map<String, String> sources) { }

  /** Datos comunes de un pedido de corrección.
   * @param confirm true si se confirmaron cambios mayores
   * @param idempotencyKey clave de idempotencia, o nulo
   * @param actor docente que corrige */
  public record Submission(boolean confirm, UUID idempotencyKey, CallerIdentity actor) { }

  /** @param courseId curso dueño
   * @param runId corrida original terminada
   * @param caseId caso del golden set
   * @param referenceScores notas nuevas
   * @param submission confirmación, clave de idempotencia y docente
   * @return la corrida derivada */
  @Transactional
  public Derived correctReferenceScores(UUID courseId, UUID runId, UUID caseId,
      Map<String, Integer> referenceScores, Submission submission) {
    final boolean confirm = submission.confirm();
    final UUID idempotencyKey = submission.idempotencyKey();
    final CallerIdentity actor = submission.actor();
    var source = terminalCourseRun(courseId, runId);
    var current = caseOf(source, caseId);
    if (referenceScores == null || referenceScores.isEmpty()) {
      throw new IllegalArgumentException("reference_scores es obligatorio");
    }
    List<ScoreDifference> differences = differences(current, referenceScores);
    requireConfirmation(differences, confirm);
    Map<String, String> sources = new LinkedHashMap<>(current.scoreSources());
    referenceScores.forEach((dimension, score) -> {
      Integer original = current.referenceScores().get(dimension);
      if (original == null || original != score.intValue()) {
        sources.put(dimension, TEACHER);
      }
    });
    return derive(courseId, source, List.of(new CaseChange(current.order(), referenceScores, sources)),
        null, idempotencyKey, actor);
  }

  /** Notas nuevas de un caso dentro de un lote de corrección.
   * @param caseId caso del golden set de la corrida original
   * @param referenceScores notas nuevas, una por criterio de ese caso */
  public record CaseScores(UUID caseId, Map<String, Integer> referenceScores) { }

  /** Corrige las notas de varios casos en un pedido: una derivada, un clon.
   * @param courseId curso dueño
   * @param runId corrida original terminada
   * @param cases notas nuevas por caso, sin repetir y al menos uno
   * @param submission confirmación, clave y docente
   * @return la corrida derivada */
  @Transactional
  public Derived correctReferenceScoresBatch(UUID courseId, UUID runId, List<CaseScores> cases,
      Submission submission) {
    var source = terminalCourseRun(courseId, runId);
    Map<UUID, CalibrationScoreCorrectionPort.CaseRef> parentCases = new LinkedHashMap<>();
    corrections.cases(source.goldenSetVersionId()).forEach(item -> parentCases.put(item.id(), item));
    List<ScoreDifference> differences = new ArrayList<>();
    List<CaseChange> changes = ReferenceScoreBatch.plan(cases, parentCases, differences);
    requireConfirmation(differences, submission.confirm());
    return derive(courseId, source, changes, null, submission.idempotencyKey(), submission.actor());
  }

  /** Acepta las notas del modelo como referencia (0 llamadas).
   * @param courseId curso dueño
   * @param runId corrida original terminada
   * @param caseIdOrNull caso puntual, o nulo para todos
   * @param submission confirmación, clave de idempotencia y docente
   * @return la corrida derivada */
  @Transactional
  public Derived acceptModelScores(UUID courseId, UUID runId, UUID caseIdOrNull, Submission submission) {
    final boolean confirm = submission.confirm();
    final UUID idempotencyKey = submission.idempotencyKey();
    final CallerIdentity actor = submission.actor();
    var source = terminalCourseRun(courseId, runId);
    List<CaseRefView> targets = caseIdOrNull == null
        ? corrections.cases(source.goldenSetVersionId()).stream().map(CaseRefView::of).toList()
        : List.of(CaseRefView.of(caseOf(source, caseIdOrNull)));
    List<CaseChange> changes = new ArrayList<>();
    List<ScoreDifference> differences = new ArrayList<>();
    for (CaseRefView target : targets) {
      var saved = corrections.savedOutput(runId, target.id());
      if (saved.isEmpty()) {
        if (caseIdOrNull != null) {
          throw new CalibrationConflictException("CALIBRATION_CASE_NOT_EVALUATED",
              "El caso no tiene salida del modelo que aceptar: reintentalo antes");
        }
        continue;
      }
      Map<String, Integer> model = saved.get().median();
      differences.addAll(differences(target.ref(), model));
      changes.add(new CaseChange(target.ref().order(), model, acceptedSources(model)));
    }
    if (changes.isEmpty()) {
      throw new CalibrationConflictException("CALIBRATION_NOTHING_TO_ACCEPT",
          "No hay casos evaluados con salida del modelo que aceptar");
    }
    requireConfirmation(differences, confirm);
    return derive(courseId, source, changes, null, idempotencyKey, actor);
  }

  /** @param courseId curso dueño
   * @param runId corrida original terminada
   * @param caseId caso a reintentar
   * @param idempotencyKey clave de idempotencia, o nulo
   * @param actor docente
   * @return la corrida derivada */
  @Transactional
  public Derived retryCase(UUID courseId, UUID runId, UUID caseId, UUID idempotencyKey, CallerIdentity actor) {
    var source = terminalCourseRun(courseId, runId);
    var current = caseOf(source, caseId);
    var saved = corrections.savedOutput(runId, caseId);
    boolean failed = saved.isEmpty();
    boolean unstable = !failed && rule.isDoubtful(saved.get().repetitions());
    if (!failed && !unstable) {
      throw new CalibrationConflictException("CALIBRATION_CASE_NOT_RETRIABLE",
          "Solo se reintenta un caso que falló o quedó inestable");
    }
    return derive(courseId, source, List.of(), List.of(current.order()), idempotencyKey, actor);
  }

  /** Vuelve a juzgar la corrida con las salidas guardadas.
   * @param courseId curso dueño
   * @param runId corrida original terminada
   * @param idempotencyKey clave de idempotencia, o nulo
   * @param actor docente
   * @return la corrida derivada */
  @Transactional
  public Derived reVerdict(UUID courseId, UUID runId, UUID idempotencyKey, CallerIdentity actor) {
    var source = terminalCourseRun(courseId, runId);
    return derive(courseId, source, List.of(), null, idempotencyKey, actor);
  }

  // Crea la derivada; con cambios de notas, antes un golden set nuevo.
  private Derived derive(UUID courseId, CalibrationScoreCorrectionPort.RunRef source,
      List<CaseChange> changes, List<Integer> rerunOrders, UUID idempotencyKey, CallerIdentity actor) {
    UUID key = idempotencyKey == null ? UUID.randomUUID() : idempotencyKey;
    var existing = corrections.derivedRunForKey(courseId, key);
    if (existing.isPresent()) {
      return view(courseId, existing.get(), source.id());
    }
    UUID goldenVersionId = source.goldenSetVersionId();
    if (!changes.isEmpty()) {
      CourseGoldenSetVersion next = goldenSets.createNextVersion(courseId, source.goldenSetVersionId(), actor);
      var nextCases = corrections.cases(next.id());
      for (CaseChange change : changes) {
        applyChange(courseId, next.id(), nextCases, change, actor);
      }
      goldenSets.publishCorrection(courseId, next.id(), actor);
      corrections.repointOpenDrafts(courseId, source.goldenSetVersionId(), next.id());
      goldenVersionId = next.id();
    }
    UUID runId = corrections.createDerivedRun(new CalibrationScoreCorrectionPort.DerivedRunRequest(courseId,
        source.id(), goldenVersionId, rerunOrders, key, actor.delegatedUserId()));
    audit.record("calibration.score_corrected", "calibration-run", runId, actor,
        "{\"parentRunId\":\"" + source.id() + "\",\"goldenSetVersionId\":\"" + goldenVersionId + "\"}");
    return view(courseId, runId, source.id());
  }

  private void applyChange(UUID courseId, UUID versionId,
      List<CalibrationScoreCorrectionPort.CaseRef> nextCases, CaseChange change, CallerIdentity actor) {
    var target = nextCases.stream().filter(item -> item.order() == change.order()).findFirst()
        .orElseThrow(() -> new IllegalStateException("La versión nueva no tiene el caso " + change.order()));
    goldenSets.updateCase(courseId, versionId, target.id(), new GoldenSetCaseInput(target.transcript(),
        target.challengeContext(), target.metadata(), target.author(),
        json.valueToTree(change.scores()), target.scoreJustifications(),
        json.valueToTree(change.sources())), actor);
  }

  private static Map<String, String> acceptedSources(Map<String, Integer> model) {
    Map<String, String> sources = new LinkedHashMap<>();
    model.keySet().forEach(dimension -> sources.put(dimension, MODEL_ACCEPTED));
    return sources;
  }

  private Derived view(UUID courseId, UUID runId, UUID parentRunId) {
    var run = corrections.findRun(courseId, runId)
        .orElseThrow(() -> new ResourceNotFoundException("La calibración no existe en el curso"));
    return new Derived(run.id(), parentRunId, run.state(), run.goldenSetVersionId(),
        corrections.casesToReevaluate(run.id()),
        corrections.usesModelAcceptedReferences(run.goldenSetVersionId()));
  }

  private CalibrationScoreCorrectionPort.RunRef terminalCourseRun(UUID courseId, UUID runId) {
    var run = corrections.findRun(courseId, runId)
        .orElseThrow(() -> new ResourceNotFoundException("La calibración no existe en el curso"));
    if (!COURSE_STAGE.equals(run.stage())) {
      throw new CalibrationConflictException("CALIBRATION_STAGE_NOT_SUPPORTED",
          "Solo se corrigen las calibraciones del curso");
    }
    if (!TERMINAL_STATES.contains(run.state())) {
      throw new CalibrationConflictException("CALIBRATION_RUN_NOT_FINISHED",
          "La calibración todavía no terminó: esperá a que termine para corregirla");
    }
    return run;
  }

  private CalibrationScoreCorrectionPort.CaseRef caseOf(CalibrationScoreCorrectionPort.RunRef source, UUID caseId) {
    return corrections.cases(source.goldenSetVersionId()).stream()
        .filter(item -> item.id().equals(caseId)).findFirst()
        .orElseThrow(() -> new ResourceNotFoundException("El caso no pertenece a la calibración"));
  }

  static List<ScoreDifference> differences(CalibrationScoreCorrectionPort.CaseRef current,
      Map<String, Integer> proposed) {
    List<ScoreDifference> differences = new ArrayList<>();
    proposed.forEach((dimension, score) -> {
      Integer original = current.referenceScores().get(dimension);
      if (original != null && Math.abs(score - original) > CONFIRMATION_THRESHOLD) {
        differences.add(new ScoreDifference(current.order(), dimension, original, score,
            Math.abs(score - original)));
      }
    });
    return differences;
  }

  private static void requireConfirmation(List<ScoreDifference> differences, boolean confirm) {
    if (!differences.isEmpty() && !confirm) {
      throw new ConfirmationRequiredException(differences);
    }
  }

  /** Caso con su id, para recorrer destinos sin repetir la búsqueda.
   * @param id id del caso en la versión original
   * @param ref caso de la versión original */
  private record CaseRefView(UUID id, CalibrationScoreCorrectionPort.CaseRef ref) {
    static CaseRefView of(CalibrationScoreCorrectionPort.CaseRef ref) {
      return new CaseRefView(ref.id(), ref);
    }
  }
}
