package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.eventId;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.ModelIdentitySuspensionUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.RecalibrationRequired;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.Suspension;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationExpirationPort;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Expira calibraciones activas cuando cambia la rúbrica, el golden set o las
 * skills del curso, y registra el hecho de
 * suspensión en el outbox de la misma transacción (D-165). */
@Service
public class CalibrationExpirationService implements ModelIdentitySuspensionUseCase {
  /**
   * Mensaje cuando una publicación deja la calibración detrás de la rúbrica.
   */
  public static final String RECALIBRATION_MESSAGE =
      "La rúbrica publicada cambió lo que usa la calibración vigente. La evaluación sigue con la calibración "
          + "actual hasta recalibrar; lanzá una calibración desde el borrador para que use lo nuevo.";

  /**
   * Mensaje cuando una publicación deja la calibración detrás del golden set.
   */
  public static final String GOLDEN_SET_RECALIBRATION_MESSAGE =
      "El Golden Set publicado cambió lo que usa la calibración vigente. La evaluación sigue con la calibración "
          + "actual hasta recalibrar; lanzá una calibración desde el borrador para que use lo nuevo.";

  /**
   * Razón de suspensión cuando cambió la identidad del modelo que certificó
   * la calibración.
   */
  public static final String MODEL_IDENTITY_CHANGED = "MODEL_IDENTITY_CHANGED";

  /** Razón de expiración/suspensión por nueva versión de rúbrica. */
  private static final String NEW_RUBRIC_VERSION = "NEW_RUBRIC_VERSION";
  /** Razón de expiración/suspensión por nueva versión de golden set. */
  private static final String NEW_GOLDEN_SET_VERSION = "NEW_GOLDEN_SET_VERSION";

  /** Fábrica única de correlación: este camino no recibe cabeceras de request.
   */
  private final CorrelationFactory correlationFactory;
  /** Loads and expires affected calibration runs. */
  private final CalibrationExpirationPort expirations;
  /** Publica el hecho de suspensión en el outbox de la misma transacción. */
  private final CalibrationActivationEventPort events;

  /**
   * Aviso de publicación; {@code message} solo viene si hace falta.
   *
   * @param required si hace falta recalibrar
   * @param message explicación, solo cuando {@code required} es true
   */
  public record RecalibrationNotice(boolean required, String message) {
    /**
     * Aviso de rúbrica: usa el mensaje por defecto de rúbricas.
     *
     * @param isRequired si hace falta recalibrar
     */
    public RecalibrationNotice(boolean isRequired) {
      this(isRequired, isRequired ? RECALIBRATION_MESSAGE : null);
    }
  }

  /** @param expirationsParam persistence port for affected calibration runs
   * @param eventsParam publisher for suspension events
   * @param correlationFactoryParam correlation factory */
  @org.springframework.beans.factory.annotation.Autowired
  public CalibrationExpirationService(
      CalibrationExpirationPort expirationsParam,
      CalibrationActivationEventPort eventsParam,
      CorrelationFactory correlationFactoryParam) {
    this.correlationFactory = Objects.requireNonNull(correlationFactoryParam, "correlationFactory es obligatorio");
    this.expirations = Objects.requireNonNull(expirationsParam, "expirations es obligatorio");
    this.events = Objects.requireNonNull(eventsParam, "events es obligatorio");
  }

  /** Expira las calibraciones activas o de plataforma cuya familia de rúbrica
   * publicó una nueva versión.
   * @param rubricFamilyId id de la familia de rúbrica cuya nueva versión */
  @Transactional
  public void expireByRubric(UUID rubricFamilyId) {
    expirations.byRubricFamily(rubricFamilyId).forEach(id -> suspend(id, NEW_RUBRIC_VERSION));
  }

  /** Expira las calibraciones activas o de plataforma cuya familia de golden
   * publicó una nueva versión.
   * @param goldenSetFamilyId id de la familia de golden set cuya nueva */
  @Transactional
  public void expireByGoldenSet(UUID goldenSetFamilyId) {
    expirations.byGoldenSetFamily(goldenSetFamilyId).forEach(id -> suspend(id, NEW_GOLDEN_SET_VERSION));
  }

  /** Indica si el curso tiene una calibración vigente (activa). Un cambio de
   * skills no la expira: se avisa que hay que recalibrar.
   * @param courseId curso a consultar
   * @return true si hay una calibración activa del curso */
  @Transactional(readOnly = true)
  public boolean hasActiveCalibration(UUID courseId) {
    return !expirations.activeByCourse(courseId).isEmpty();
  }

  /**
   * Publicar una versión nueva de la familia de rúbrica NO expira la
   * calibración vigente: la deja gobernando la evaluación hasta que una
   * recalibración la reemplace. Solo informa si hace falta recalibrar.
   * @param rubricFamilyId familia de la rúbrica publicada
   * @return aviso; {@code required} si una calibración vigente usa esa
   *   familia
   */
  @Transactional(readOnly = true)
  public RecalibrationNotice rubricPublished(UUID rubricFamilyId) {
    return new RecalibrationNotice(!expirations.byRubricFamily(rubricFamilyId).isEmpty());
  }

  /**
   * Publicar una versión nueva de golden set NO expira la calibración
   * vigente: la deja gobernando la evaluación hasta que una recalibración la
   * reemplace. Solo informa si hace falta recalibrar.
   * @param goldenSetFamilyId familia del golden set publicado
   * @return aviso; {@code required} si una calibración vigente usa esa
   *   familia
   */
  @Transactional(readOnly = true)
  public RecalibrationNotice goldenSetPublished(UUID goldenSetFamilyId) {
    boolean required = !expirations.byGoldenSetFamily(goldenSetFamilyId).isEmpty();
    return new RecalibrationNotice(required, required ? GOLDEN_SET_RECALIBRATION_MESSAGE : null);
  }

  /** Expira una corrida concreta cuyo conjunto de skills dejó de ser el del
   * curso. Va en transacción propia: debe quedar guardado aunque quien la pide
   * deshaga su trabajo al rechazar la activación.
   * @param runId corrida a expirar */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void expireRunBySkills(UUID runId) {
    expirations.expire(runId, "SKILLS_CHANGED");
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean suspendForModelChange(UUID runId) {
    if (!expirations.isPassed(runId)) {
      return false;
    }
    var challenge = expirations.challengeRun(runId);
    if (challenge.isPresent()) {
      suspendChallengeRun(runId, challenge.get());
    } else {
      suspend(runId, MODEL_IDENTITY_CHANGED);
    }
    return true;
  }

  /**
   * Suspende la calibración propia de un desafío. Sin fila en las activas del
   * curso, su activación es la corrida y el hecho lleva el desafío.
   * @param runId corrida del desafío
   * @param target curso y desafío de la corrida
   */
  private void suspendChallengeRun(UUID runId, CalibrationExpirationPort.ChallengeRun target) {
    expirations.expire(runId, MODEL_IDENTITY_CHANGED);
    expirations.releaseChallengeSlot(runId);
    if (events == null) {
      return;
    }
    expirations.stage(runId).ifPresent(stage -> {
      UUID eventId = eventId(runId, "CALIBRATION_SUSPENDED");
      events.suspended(
          new Suspension(eventId, runId, target.courseId(), stage, target.challengeId(),
              MODEL_IDENTITY_CHANGED, OffsetDateTime.now()),
          correlation(eventId));
    });
  }

  /** Marca la corrida como expirada y, si es la calibración activa de un curso,
   * registra la suspensión de esa activación en el outbox transaccional
   * (D-165). Las corridas de plataforma sin curso activo no tienen activación
   * que suspender, pero sí emiten el hecho de recalibración requerida.
   * @param runId corrida a expirar
   * @param reason código del motivo de expiración/suspensión */
  private void suspend(UUID runId, String reason) {
    expirations.expire(runId, reason);
    if (events == null) {
      return;
    }
    UUID courseId = expirations.activeCourse(runId);
    if (courseId == null) {
      emitPlatformRecalibration(runId, reason);
      return;
    }
    expirations.stage(runId)
        .ifPresent(
            stage -> {
              UUID activationId = expirations.activeActivation(courseId, runId);
              UUID eventId = eventId(activationId, "CALIBRATION_SUSPENDED");
              events.suspended(
                  new Suspension(
                      eventId, activationId, courseId, stage, null, reason, OffsetDateTime.now()),
                  correlation(eventId));
            });
  }

  /** Emite el hecho de recalibración requerida cuando la corrida expirada es de
   * plataforma; las corridas de curso sin activación siguen siendo no-op
   * (defensivo).
   * @param runId corrida expirada
   * @param reason motivo de expiración */
  private void emitPlatformRecalibration(UUID runId, String reason) {
    expirations.stage(runId)
        .filter("PLATFORM"::equals)
        .ifPresent(
            stage -> {
              UUID eventId = recalibrationEventId(runId, reason);
              events.recalibrationRequired(
                  new RecalibrationRequired(runId, "PLATFORM", reason, OffsetDateTime.now()),
                  correlation(eventId));
            });
  }

  /** Identidad determinista del hecho de recalibración: misma corrida y motivo
   * producen el mismo id, de modo que un reintento colisione en el outbox.
   * @param runId corrida que requiere recalibración
   * @param reason motivo de expiración
   * @return UUID estable derivado de la identidad de negocio del hecho */
  private static UUID recalibrationEventId(UUID runId, String reason) {
    return UUID.nameUUIDFromBytes(
        ("llm.calibration-event.v1/CALIBRATION_RECALIBRATION_REQUIRED/" + runId + "/" + reason)
            .getBytes(StandardCharsets.UTF_8));
  }

  /** Inicia la correlación en el origen del hecho: este camino no recibe
   * cabeceras de request, así que la fábrica la deriva determinísticamente de
   * la identidad de la suspensión, de modo que un reintento conserve el
   * trace-id.
   * @param eventId identidad determinista del hecho de suspensión
   * @return correlación válida para el puerto de eventos */
  private Correlation correlation(UUID eventId) {
    CorrelationFactory.Correlation resolved = correlationFactory.resolve(null, null, eventId);
    return new Correlation(resolved.requestId(), resolved.traceparent());
  }
}
