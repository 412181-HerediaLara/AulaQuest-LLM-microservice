package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionCommand;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationAppeal;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationForCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreCorrectedEvent;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationAppealPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationCorrectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PublishedEvaluationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.AttemptScore;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** El docente corrige o confirma la nota de un intento (US #4424).
 * Agrega un registro: la evaluación original no cambia. Un LOW_CONFIDENCE
 * sobre una nota retenida (R3) resuelve su duda y publica la nota final;
 * LOW_CONFIDENCE exige un total que coincida, a un punto, con la media
 * ponderada de las dimensiones. Ver el contrato OpenAPI de corrections. */
@Service
public class EvaluationCorrectionService {
  /** Evento que informa la nota vigente tras una corrección. */
  public static final String SCORE_CORRECTED = "SCORE_CORRECTED";

  /** Puntaje máximo de una nota o dimensión. */
  private static final int MAX_SCORE = 100;

  /** Diferencia de redondeo tolerada entre el total pedido y el calculado. */
  private static final int TOTAL_TOLERANCE = 1;

  /** Evaluaciones publicadas, append-only. */
  private final PublishedEvaluationQueryPort published;

  /** Apelaciones registradas. */
  private final EvaluationAppealPort appeals;

  /** Correcciones registradas. */
  private final EvaluationCorrectionPort corrections;

  /** Outbox transaccional de eventos. */
  private final KafkaEventProducer events;

  /** Liberación de la nota retenida al resolver su duda. */
  private final EvaluationDoubtReleaseService releases;

  /** Si se informa por evento; apagado hasta la conformidad de Tema 05. */
  private final boolean eventEnabled;

  /** @param publishedParam evaluaciones publicadas
   * @param appealsParam apelaciones registradas
   * @param correctionsParam correcciones registradas
   * @param eventsParam outbox transaccional de eventos
   * @param releasesParam liberación de la nota retenida
   * @param eventEnabledParam si se publica SCORE_CORRECTED */
  public EvaluationCorrectionService(
      PublishedEvaluationQueryPort publishedParam,
      EvaluationAppealPort appealsParam,
      EvaluationCorrectionPort correctionsParam,
      KafkaEventProducer eventsParam,
      EvaluationDoubtReleaseService releasesParam,
      @Value("${llm.evaluation.score-corrected-event.enabled:false}") boolean eventEnabledParam) {
    this.published = publishedParam;
    this.appeals = appealsParam;
    this.corrections = correctionsParam;
    this.events = eventsParam;
    this.releases = releasesParam;
    this.eventEnabled = eventEnabledParam;
  }

  /** @param courseId curso del docente
   * @param attemptId intento a corregir
   * @param teacherId docente que corrige
   * @param command pedido de corrección
   * @return la corrección registrada
   * @throws CodedException 400, 404 o 409 */
  @Transactional
  public EvaluationCorrection correct(
      UUID courseId, UUID attemptId, UUID teacherId, CorrectionCommand command) {
    validate(command);
    PublishedEvaluationForCorrection evaluation =
        published
            .findPublishedForCorrection(attemptId)
            .filter(row -> row.courseCohortId().equals(courseId))
            .orElseThrow(
                () ->
                    new CodedException(
                        CatalogCodes.LLM_EVALUATION_NOT_FOUND,
                        TeacherEvaluationQueryService.NOT_FOUND,
                        Map.of("attemptId", attemptId.toString())));
    // Primero la duda y luego la evaluación, como el worker.
    Optional<EvaluationDoubt> open = releases.lockForCorrection(attemptId, command.origin());
    corrections.lock(evaluation.id());
    ScoreSnapshot previous =
        corrections
            .findLatest(evaluation.id())
            .map(EvaluationCorrection::next)
            .orElseGet(() -> original(evaluation));
    var correction =
        new EvaluationCorrection(
            UUID.randomUUID(),
            new EvaluationCorrection.Target(
                evaluation.id(), attemptId, courseId, evaluation.learnerId()),
            new EvaluationCorrection.Decision(
                appealOf(command.origin(), evaluation),
                teacherId,
                command.origin(),
                command.outcome(),
                command.reason().trim()),
            previous,
            next(command, previous, evaluation, open.isPresent()),
            null);
    EvaluationCorrection saved =
        corrections
            .insert(correction)
            .orElseThrow(
                () ->
                    new CodedException(
                        CatalogCodes.LLM_APPEAL_ALREADY_RESOLVED,
                        "La apelación de esta nota ya fue resuelta",
                        Map.of("attemptId", attemptId.toString())));
    if (open.isPresent()) {
      release(open.get(), saved, teacherId);
    } else {
      publish(saved, evaluation);
    }
    return saved;
  }

  // Cierra la duda y publica la nota final. Si el vencimiento se adelantó,
  // se deshace todo y el docente recibe el 409.
  private void release(EvaluationDoubt doubt, EvaluationCorrection saved, UUID teacherId) {
    if (!releases.resolveByTeacher(doubt, teacherId, saved)) {
      throw EvaluationDoubtReleaseService.alreadyReleased(doubt.attemptId());
    }
  }

  private void publish(EvaluationCorrection saved, PublishedEvaluationForCorrection evaluation) {
    if (!eventEnabled || saved.decision().outcome() != CorrectionOutcome.CORRECTED) {
      return;
    }
    var target = saved.target();
    events.enqueueForCourse(
        KafkaTopics.LLM_EVENTS,
        target.attemptId().toString(),
        SCORE_CORRECTED,
        new ScoreCorrectedEvent(
            new ScoreCorrectedEvent.Identity(
                target.attemptId(), target.courseCohortId(), target.learnerId()),
            new ScoreCorrectedEvent.Details(
                saved.id(),
                evaluation.rubricVersionId(),
                saved.previous().score(),
                saved.next().score(),
                saved.next().dimensions(),
                saved.decision().origin().name())),
        target.courseCohortId());
  }

  private UUID appealOf(CorrectionOrigin origin, PublishedEvaluationForCorrection evaluation) {
    if (origin != CorrectionOrigin.APPEAL) {
      return null;
    }
    return appeals
        .findByEvaluation(evaluation.id())
        .map(EvaluationAppeal::id)
        .orElseThrow(
            () ->
                new CodedException(
                    CatalogCodes.LLM_APPEAL_NOT_FOUND_FOR_GRADE,
                    "Esa nota no tiene una apelación para resolver",
                    Map.of("evaluationId", evaluation.id().toString())));
  }

  private static ScoreSnapshot original(PublishedEvaluationForCorrection evaluation) {
    Map<String, Integer> dimensions = new LinkedHashMap<>();
    evaluation.dimensions().stream()
        .sorted(Comparator.comparingInt(PublishedEvaluationForCorrection.DimensionScore::displayOrder))
        .forEach(dimension -> dimensions.put(dimension.dimensionKey(), dimension.score()));
    return new ScoreSnapshot(evaluation.score(), dimensions);
  }

  private static ScoreSnapshot next(
      CorrectionCommand command,
      ScoreSnapshot previous,
      PublishedEvaluationForCorrection evaluation,
      boolean resolvesDoubt) {
    if (command.outcome() == CorrectionOutcome.UPHELD) {
      return previous;
    }
    var proposed = command.proposed();
    requireScore(proposed.score(), "score");
    if (!proposed.dimensions().keySet().equals(previous.dimensions().keySet())) {
      throw badRequest(
          "dimensions debe tener exactamente las dimensiones de la evaluación: "
              + previous.dimensions().keySet());
    }
    Map<String, Integer> dimensions = new LinkedHashMap<>();
    previous
        .dimensions()
        .keySet()
        .forEach(
            key -> {
              Integer value = proposed.dimensions().get(key);
              requireScore(value, "dimensions." + key);
              dimensions.put(key, value);
            });
    var next = new ScoreSnapshot(totalOf(command, proposed.score(), dimensions, evaluation, resolvesDoubt), dimensions);
    if (next.equals(previous)) {
      throw badRequest("La corrección no cambia la nota ni las dimensiones vigentes");
    }
    return next;
  }

  // En LOW_CONFIDENCE el total pedido debe coincidir, a un punto, con la
  // media ponderada. Sin pesos conocidos se acepta el del pedido.
  private static int totalOf(
      CorrectionCommand command,
      int requested,
      Map<String, Integer> dimensions,
      PublishedEvaluationForCorrection evaluation,
      boolean resolvesDoubt) {
    Map<String, BigDecimal> weights = new LinkedHashMap<>();
    evaluation.dimensions().forEach(d -> weights.put(d.dimensionKey(), d.weight()));
    if (command.origin() != CorrectionOrigin.LOW_CONFIDENCE || weights.containsValue(null)) {
      return requested;
    }
    int weighted;
    try {
      weighted = AttemptScore.of(dimensions, weights).overall();
    } catch (IllegalArgumentException unusableWeights) {
      return requested;
    }
    if (Math.abs(weighted - requested) > TOTAL_TOLERANCE) {
      throw CatalogCodes.invalid(
          "score no coincide con la media ponderada de las dimensiones (" + weighted + ")",
          "score",
          CatalogCodes.VALIDATION_INVALID_VALUE,
          Map.of("expected", weighted));
    }
    // Al resolver una nota retenida se publica el cálculo exacto del
    // servicio (RF-IA-15); en los demás casos queda el del docente.
    return resolvesDoubt ? weighted : requested;
  }

  private static void validate(CorrectionCommand command) {
    if (command == null || command.origin() == null || command.outcome() == null) {
      throw badRequest("origin y outcome son obligatorios");
    }
    if (command.reason() == null || command.reason().isBlank()) {
      throw badRequest("El motivo de la corrección es obligatorio");
    }
    if (command.reason().trim().length() > EvaluationAppealService.MAX_REASON) {
      throw badRequest(
          "El motivo no puede superar los " + EvaluationAppealService.MAX_REASON + " caracteres");
    }
    boolean corrected = command.outcome() == CorrectionOutcome.CORRECTED;
    var proposed = command.proposed();
    if (corrected
        && (proposed == null || proposed.score() == null || proposed.dimensions() == null)) {
      throw badRequest("score y dimensions son obligatorios para corregir la nota");
    }
    if (!corrected && proposed != null) {
      throw badRequest("Mantener la nota no lleva score ni dimensions");
    }
  }

  private static void requireScore(Integer score, String field) {
    if (score == null || score < 0 || score > MAX_SCORE) {
      throw CatalogCodes.invalid(
          field + " debe estar entre 0 y " + MAX_SCORE,
          field,
          CatalogCodes.VALIDATION_OUT_OF_RANGE,
          Map.of("min", 0, "max", MAX_SCORE));
    }
  }

  private static CodedException badRequest(String reason) {
    return CatalogCodes.invalid(reason);
  }
}
