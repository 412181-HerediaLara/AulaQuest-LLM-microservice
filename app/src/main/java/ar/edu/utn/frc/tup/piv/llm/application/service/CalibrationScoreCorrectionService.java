package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationScoreCorrectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Corrige los puntajes de una corrida terminada sin volver a pagar todo.
 *
 * <p>Cada operación crea una corrida derivada que apunta a la original
 * ({@code parent_run_id}); la original nunca cambia. Las correcciones de notas
 * crean una versión nueva del golden set (clon de la de la corrida, publicada sin
 * expirar la calibración vigente); las operaciones sin cambio de notas reusan la
 * versión de la original. La derivada copia las salidas guardadas y solo llama al
 * proveedor para los casos que hay que volver a evaluar. */
@Service
public class CalibrationScoreCorrectionService {
  /** Diferencia por dimensión que exige confirmación explícita. */
  public static final int CONFIRMATION_THRESHOLD = 20;
  /** Dispersión máxima entre repeticiones válidas antes de considerar inestable un caso. */
  public static final int UNSTABLE_SPREAD = 15;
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

  /** @param correctionsParam puerto de corrección
   * @param goldenSetsParam servicio del golden set del curso
   * @param auditParam auditoría
   * @param jsonParam serializador JSON */
  public CalibrationScoreCorrectionService(CalibrationScoreCorrectionPort correctionsParam,
      CourseGoldenSetService goldenSetsParam, AuditRecordPort auditParam, ObjectMapper jsonParam) {
    this.corrections = correctionsParam;
    this.goldenSets = goldenSetsParam;
    this.audit = auditParam;
    this.json = jsonParam;
  }

  /** Corrida derivada creada por una operación.
   * @param runId derivada
   * @param parentRunId original
   * @param state estado inicial de la derivada
   * @param goldenSetVersionId versión del golden set que usa la derivada
   * @param casesToReevaluate casos que la derivada evaluará con el proveedor
   * @param sinReferenciaHumanaIndependiente true si alguna nota viene de MODEL_ACCEPTED */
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
    private final transient List<ScoreDifference> differences;

    /** @param differencesParam diferencias que exigen confirmación */
    public ConfirmationRequiredException(List<ScoreDifference> differencesParam) {
      super("Hay notas que cambian más de " + CONFIRMATION_THRESHOLD + " puntos; confirmá el cambio");
      this.differences = List.copyOf(differencesParam);
    }

    /** @return diferencias que exigen confirmación */
    public List<ScoreDifference> differences() {
      return differences;
    }
  }

  /** Cambio pedido para un caso de la versión nueva.
   * @param order posición del caso
   * @param scores notas nuevas por dimensión
   * @param sources procedencia por dimensión */
  private record CaseChange(int order, Map<String, Integer> scores, Map<String, String> sources) { }

  /** Corrige la nota de referencia de un caso (0 llamadas al modelo).
   * @param courseId curso dueño
   * @param runId corrida original, terminada
   * @param caseId caso del golden set de la corrida
   * @param referenceScores notas nuevas por dimensión
   * @param confirm true si el docente confirmó cambios mayores a 20
   * @param idempotencyKey clave de idempotencia, o nulo
   * @param actor docente
   * @return la corrida derivada */
  @Transactional
  public Derived correctReferenceScores(UUID courseId, UUID runId, UUID caseId,
      Map<String, Integer> referenceScores, boolean confirm, UUID idempotencyKey, CallerIdentity actor) {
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

  /** Acepta las notas del modelo como referencia, en un caso o en todos (0 llamadas).
   * @param courseId curso dueño
   * @param runId corrida original, terminada
   * @param caseIdOrNull caso puntual, o nulo para todos los evaluados
   * @param confirm true si el docente confirmó cambios mayores a 20
   * @param idempotencyKey clave de idempotencia, o nulo
   * @param actor docente
   * @return la corrida derivada */
  @Transactional
  public Derived acceptModelScores(UUID courseId, UUID runId, UUID caseIdOrNull, boolean confirm,
      UUID idempotencyKey, CallerIdentity actor) {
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
      Map<String, String> sources = new LinkedHashMap<>();
      model.keySet().forEach(dimension -> sources.put(dimension, MODEL_ACCEPTED));
      changes.add(new CaseChange(target.ref().order(), model, sources));
    }
    if (changes.isEmpty()) {
      throw new CalibrationConflictException("CALIBRATION_NOTHING_TO_ACCEPT",
          "No hay casos evaluados con salida del modelo que aceptar");
    }
    requireConfirmation(differences, confirm);
    return derive(courseId, source, changes, null, idempotencyKey, actor);
  }

  /** Vuelve a evaluar un caso que falló o quedó inestable (solo ese caso: 3
   * repeticiones contra el proveedor).
   * @param courseId curso dueño
   * @param runId corrida original, terminada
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
    boolean unstable = !failed && isUnstable(saved.get().repetitions());
    if (!failed && !unstable) {
      throw new CalibrationConflictException("CALIBRATION_CASE_NOT_RETRIABLE",
          "Solo se reintenta un caso que falló o quedó inestable");
    }
    return derive(courseId, source, List.of(), List.of(current.order()), idempotencyKey, actor);
  }

  /** Vuelve a juzgar la corrida con las salidas guardadas (0 llamadas), por
   * ejemplo después de cambiar los umbrales.
   * @param courseId curso dueño
   * @param runId corrida original, terminada
   * @param idempotencyKey clave de idempotencia, o nulo
   * @param actor docente
   * @return la corrida derivada */
  @Transactional
  public Derived reVerdict(UUID courseId, UUID runId, UUID idempotencyKey, CallerIdentity actor) {
    var source = terminalCourseRun(courseId, runId);
    return derive(courseId, source, List.of(), null, idempotencyKey, actor);
  }

  /** @param repetitions repeticiones válidas de un caso, o nulo
   * @return true si la dispersión por dimensión supera {@link #UNSTABLE_SPREAD} */
  static boolean isUnstable(List<Map<String, Integer>> repetitions) {
    if (repetitions == null || repetitions.size() < 2) {
      return false;
    }
    Map<String, int[]> bounds = new TreeMap<>();
    for (Map<String, Integer> repetition : repetitions) {
      repetition.forEach((dimension, score) -> {
        int[] range = bounds.computeIfAbsent(dimension, key -> new int[] {Integer.MAX_VALUE, Integer.MIN_VALUE});
        range[0] = Math.min(range[0], score);
        range[1] = Math.max(range[1], score);
      });
    }
    return bounds.values().stream().anyMatch(range -> range[1] - range[0] > UNSTABLE_SPREAD);
  }

  /** Crea la derivada: si hay cambios de notas, primero una versión nueva del golden
   * set, editada y publicada sin expirar la calibración vigente.
   * @param courseId curso dueño
   * @param source corrida original
   * @param changes cambios de notas por orden de caso; vacío si no cambia el golden
   * @param rerunOrders órdenes de caso a volver a evaluar, o nulo
   * @param idempotencyKey clave de idempotencia, o nulo
   * @param actor docente
   * @return la derivada */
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
        var target = nextCases.stream().filter(item -> item.order() == change.order()).findFirst()
            .orElseThrow(() -> new IllegalStateException("La versión nueva no tiene el caso " + change.order()));
        goldenSets.updateCase(courseId, next.id(), target.id(), new GoldenSetCaseInput(target.transcript(),
            target.challengeContext(), target.metadata(), target.author(),
            json.valueToTree(change.scores()), target.scoreJustifications(),
            json.valueToTree(change.sources())), actor);
      }
      goldenSets.publishForCalibration(courseId, next.id(), actor);
      corrections.repointOpenDrafts(courseId, source.goldenSetVersionId(), next.id());
      goldenVersionId = next.id();
    }
    UUID runId = corrections.createDerivedRun(courseId, source.id(), goldenVersionId, rerunOrders, key,
        actor.delegatedUserId());
    audit.record("calibration.score_corrected", "calibration-run", runId, actor,
        "{\"parentRunId\":\"" + source.id() + "\",\"goldenSetVersionId\":\"" + goldenVersionId + "\"}");
    return view(courseId, runId, source.id());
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

  private static List<ScoreDifference> differences(CalibrationScoreCorrectionPort.CaseRef current,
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
