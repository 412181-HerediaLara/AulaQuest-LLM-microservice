package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationForRelease;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationDoubtPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PublishedEvaluationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationCandidatesPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.AttemptIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluatorInfo;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreCalculated;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubtState;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Libera una nota retenida (R3): cierra la duda y publica la nota final
 * en la misma transacción, por confirmación, corrección o vencimiento.
 * La duda se resuelve con un UPDATE condicionado a que siga abierta: gana
 * uno solo y solo ese publica, así que sale un evento por intento. */
@Service
public class EvaluationDoubtReleaseService {
  /** Nombre del parámetro del intento en los errores. */
  private static final String ATTEMPT_ID = "attemptId";
  /** Logger de las liberaciones. */
  private static final Logger LOG = LoggerFactory.getLogger(EvaluationDoubtReleaseService.class);

  /** Dudas de la IA sobre una nota. */
  private final EvaluationDoubtPort doubts;
  /** Evaluaciones publicadas, de donde sale el contenido del evento. */
  private final PublishedEvaluationQueryPort published;
  /** Outbox transaccional de eventos. */
  private final KafkaEventProducer events;
  /** Organización con que se leen y se publican los datos de la duda. */
  private final OrganizationScopeContext organizations;
  /** Reloj del vencimiento. */
  private final Clock clock;
  /** Candidatos de verificación; nulo sin memoria. */
  private VerificationCandidatesPort candidates;

  /** @param doubtsParam dudas de la IA sobre una nota
   * @param publishedParam evaluaciones publicadas
   * @param eventsParam outbox transaccional de eventos
   * @param organizationsParam contexto de organización de la operación
   * @param clockParam reloj del vencimiento */
  public EvaluationDoubtReleaseService(
      EvaluationDoubtPort doubtsParam,
      PublishedEvaluationQueryPort publishedParam,
      KafkaEventProducer eventsParam,
      OrganizationScopeContext organizationsParam,
      Clock clockParam) {
    this.doubts = doubtsParam;
    this.published = publishedParam;
    this.events = eventsParam;
    this.organizations = organizationsParam;
    this.clock = clockParam;
  }

  /** @param candidatesParam candidatos de verificación del curso */
  @Autowired(required = false)
  public void setCandidates(VerificationCandidatesPort candidatesParam) {
    this.candidates = candidatesParam;
  }

  /** @param excluded intentos que no se devuelven
   * @param limit máximo de intentos
   * @return intentos con la duda vencida, de la más antigua a la más nueva */
  public List<UUID> dueAttempts(Collection<UUID> excluded, int limit) {
    return doubts.dueAttemptIds(clock.instant(), excluded, limit);
  }

  /** Libera la nota retenida de un intento si su duda sigue vencida, con la
   * nota de la IA sin revisar. Transacción propia por intento: si falla, no
   * arrastra a las demás. Una duda tomada por otro se saltea (SKIP LOCKED).
   * @param attemptId intento a liberar
   * @return {@code true} si se liberó; {@code false} si ya la resolvió otro,
   *     la tiene otra transacción o dejó de estar vencida */
  @Transactional
  public boolean releaseDue(UUID attemptId) {
    Optional<EvaluationDoubt> due = doubts.lockDueByAttempt(attemptId, clock.instant());
    if (due.isEmpty()) {
      return false;
    }
    EvaluationDoubt doubt = due.get();
    try (var ignored = organizations.bindOrganization(doubt.scope().organizationId())) {
      Instant now = clock.instant();
      boolean released = resolveAndPublish(
          doubt, EvaluationDoubtState.AUTO_RELEASED, new EvaluationDoubt.Resolution(now, null, null), null);
      if (released) {
        LOG.info("Nota liberada sin revisar al vencer el plazo [attempt={}, curso={}, vencia={}]",
            doubt.attemptId(), doubt.scope().courseCohortId(), doubt.releaseDueAt());
      }
      return released;
    }
  }

  /** @param dueBefore instante de corte
   * @return notas retenidas vencidas en ese instante o antes, sin liberar */
  public long overdueCount(Instant dueBefore) {
    return doubts.countDueBefore(dueBefore);
  }

  /** Toma la duda con su lock y decide si esta corrección puede seguir.
   * @param attemptId intento a corregir
   * @param origin motivo de la corrección
   * @return la duda abierta que va a resolver, o vacío si no hay retención
   * @throws CodedException 409 si retenida con otro origen o ya liberada */
  @Transactional(propagation = Propagation.MANDATORY)
  public Optional<EvaluationDoubt> lockForCorrection(UUID attemptId, CorrectionOrigin origin) {
    Optional<EvaluationDoubt> found = doubts.lockByAttempt(attemptId);
    if (found.isEmpty()) {
      return Optional.empty();
    }
    EvaluationDoubtState state = found.get().state();
    boolean lowConfidence = origin == CorrectionOrigin.LOW_CONFIDENCE;
    if (state == EvaluationDoubtState.UNDER_REVIEW) {
      if (!lowConfidence) {
        throw new CodedException(
            CatalogCodes.LLM_GRADE_UNDER_REVIEW,
            "La nota está retenida en revisión: solo se resuelve confirmándola o corrigiéndola",
            Map.of(ATTEMPT_ID, attemptId.toString()));
      }
      return found;
    }
    if (lowConfidence && state != EvaluationDoubtState.NOT_HELD) {
      throw alreadyReleased(attemptId);
    }
    return Optional.empty();
  }

  /** @param attemptId intento cuya nota ya se liberó
   * @return el 409 que recibe quien llegó tarde */
  public static CodedException alreadyReleased(UUID attemptId) {
    return new CodedException(
        CatalogCodes.LLM_DOUBT_ALREADY_RELEASED,
        "La nota ya se liberó: venció el plazo o alguien la resolvió antes",
        Map.of(ATTEMPT_ID, attemptId.toString()));
  }

  /** El docente resolvió la duda con una corrección ya registrada:
   * UPHELD la confirma y CORRECTED la corrige. Publica la nota final.
   * @param doubt duda abierta, bloqueada con {@code lockByAttempt}
   * @param teacherId docente que resolvió
   * @param correction corrección registrada en esta misma transacción
   * @return {@code false} si otro la resolvió antes y no se publicó nada */
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean resolveByTeacher(
      EvaluationDoubt doubt, UUID teacherId, EvaluationCorrection correction) {
    boolean corrected = correction.decision().outcome() == CorrectionOutcome.CORRECTED;
    return resolveAndPublish(
        doubt,
        corrected ? EvaluationDoubtState.CORRECTED : EvaluationDoubtState.CONFIRMED,
        new EvaluationDoubt.Resolution(clock.instant(), teacherId, corrected ? correction.id() : null),
        corrected ? correction.next() : null);
  }

  /** Resuelve una duda abierta, bloqueada, y publica la nota final.
   * @param doubt duda abierta, tal como se leyó con su lock
   * @param target CONFIRMED, CORRECTED o AUTO_RELEASED
   * @param resolution cuándo, quién y con qué corrección se resolvió
   * @param corrected nota del docente, o {@code null} para la de la IA
   * @return {@code false} si otro la resolvió antes y no se publicó nada */
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean resolveAndPublish(
      EvaluationDoubt doubt,
      EvaluationDoubtState target,
      EvaluationDoubt.Resolution resolution,
      ScoreSnapshot corrected) {
    Optional<EvaluationDoubt> resolved = doubts.resolve(doubt, target, resolution);
    if (resolved.isEmpty()) {
      return false;
    }
    recordCandidate(doubt, target);
    PublishedEvaluationForRelease evaluation =
        published
            .findForRelease(doubt.attemptId())
            .orElseThrow(
                () -> new IllegalStateException(
                    "La duda " + doubt.attemptId() + " no tiene su evaluación publicada"));
    String attemptKey = doubt.attemptId().toString();
    if (events.alreadyEnqueued(AttemptEvaluationService.SCORE_CALCULATED, attemptKey)) {
      LOG.warn("El intento {} ya tenía su SCORE_CALCULATED: no se publica otro", attemptKey);
      return true;
    }
    events.enqueueForCourse(
        KafkaTopics.LLM_EVENTS,
        attemptKey,
        AttemptEvaluationService.SCORE_CALCULATED,
        scoreOf(doubt, evaluation, corrected),
        doubt.scope().courseCohortId());
    return true;
  }

  // Lo que el docente resolvió pasa a ser candidato a caso de la próxima
  // calibración, en la misma transacción. Solo cuenta si un docente decidió:
  // la liberación sin revisar no es una referencia.
  private void recordCandidate(EvaluationDoubt doubt, EvaluationDoubtState target) {
    if (candidates != null
        && (target == EvaluationDoubtState.CONFIRMED || target == EvaluationDoubtState.CORRECTED)) {
      candidates.recordResolved(
          doubt.scope().organizationId(), doubt.scope().courseCohortId(), doubt.attemptId());
    }
  }

  private static ScoreCalculated scoreOf(
      EvaluationDoubt doubt, PublishedEvaluationForRelease evaluation, ScoreSnapshot corrected) {
    Map<String, Integer> dimensions = new LinkedHashMap<>();
    Map<String, String> justifications = new LinkedHashMap<>();
    evaluation.dimensions().forEach(dimension -> {
      dimensions.put(
          dimension.key(),
          corrected == null ? dimension.score() : corrected.dimensions().get(dimension.key()));
      String justification = evaluation.justifications().get(dimension.key());
      if (justification != null) {
        justifications.put(dimension.key(), justification);
      }
    });
    var rubric = evaluation.rubric();
    return new ScoreCalculated(
        new AttemptIdentity(
            doubt.attemptId(), doubt.scope().courseCohortId(), evaluation.learnerId()),
        new ScoreDetails(
            rubric.versionId(),
            RubricKind.MODULAR_CUSTOM.name().equalsIgnoreCase(rubric.kind())
                ? RubricKind.MODULAR_CUSTOM
                : RubricKind.DEFAULT_INSTITUTIONAL,
            corrected == null ? evaluation.score() : corrected.score(),
            dimensions,
            justifications,
            new EvaluatorInfo(rubric.provider(), rubric.model()),
            false));
  }
}
