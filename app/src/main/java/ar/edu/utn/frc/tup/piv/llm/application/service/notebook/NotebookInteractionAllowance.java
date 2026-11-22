package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Slot;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatAllowance;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookResetTime;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Límite de interacciones del cuaderno que fija el docente, contado en la base
 * por curso, alumno y período, y el techo antiabuso de quien responde con su
 * propia key, que no cobra pero sigue gastando embedding y moderación. */
@Service
public class NotebookInteractionAllowance implements AgentChatAllowance {
  /** Regla de cada curso. */
  private final NotebookCourseSettingsService settings;
  /** Interacciones usadas. */
  private final InteractionUsagePort counter;
  /** Reloj del período. */
  private final Clock clock;
  /** Zona en la que empieza cada período, y techo diario con la key propia. */
  private final Window window;

  /** @param settingsParam regla de cada curso
   * @param usageParam interacciones usadas
   * @param clockParam reloj del período
   * @param zoneParam zona en la que empieza cada período
   * @param ownKeyDailyParam techo diario antiabuso con la key propia */
  @Autowired
  public NotebookInteractionAllowance(NotebookCourseSettingsService settingsParam, InteractionUsagePort usageParam,
      Clock clockParam, @Value("${llm.agent.notebook.reset-zone:America/Argentina/Cordoba}") String zoneParam,
      @Value("${llm.agent.notebook.student-key-daily-ceiling:300}") int ownKeyDailyParam) {
    this(settingsParam, usageParam, clockParam, new Window(ZoneId.of(zoneParam), ownKeyDailyParam));
  }

  /** @param settingsParam regla de cada curso
   * @param usageParam interacciones usadas
   * @param clockParam reloj del período
   * @param windowParam zona del período y techo con la key propia */
  public NotebookInteractionAllowance(NotebookCourseSettingsService settingsParam, InteractionUsagePort usageParam,
      Clock clockParam, Window windowParam) {
    this.settings = settingsParam;
    this.counter = usageParam;
    this.clock = clockParam;
    this.window = windowParam;
  }

  /** {@inheritDoc} */
  @Override
  public void ensureAvailable(UUID courseCohortId, UUID learnerId, Lane lane) {
    var current = windowOf(courseCohortId, learnerId, lane);
    if (counter.used(current.slot(courseCohortId, learnerId, lane)) >= current.rule().limit()) {
      throw exhausted(current, lane);
    }
  }

  /** {@inheritDoc} */
  @Override
  public Slot consume(UUID courseCohortId, UUID learnerId, Lane lane) {
    var current = windowOf(courseCohortId, learnerId, lane);
    Slot charged = current.slot(courseCohortId, learnerId, lane);
    if (!counter.consume(charged, current.rule().limit())) {
      throw exhausted(current, lane);
    }
    return charged;
  }

  /** {@inheritDoc} */
  @Override
  public void release(Slot charged) {
    // La misma fila que se cobró, aunque el docente haya cambiado el período.
    if (charged != null) {
      counter.release(charged);
    }
  }

  /** {@inheritDoc} */
  @Override
  public Usage usage(UUID courseCohortId, UUID learnerId, Lane lane) {
    var current = windowOf(courseCohortId, learnerId, lane);
    int used = counter.used(current.slot(courseCohortId, learnerId, lane));
    return new Usage(current.rule().limit(), used, current.rule().period().name(),
        current.nextReset().toOffsetDateTime(), lane);
  }

  // La ventana que contiene a ahora: con la key propia, el techo diario a las
  // 00:00; con la del curso, el límite y el día y la hora que rigen en el curso
  // para ese alumno: el chequeo previo y el cobro miran la misma ventana.
  private Current windowOf(UUID courseCohortId, UUID learnerId, Lane lane) {
    ZonedDateTime now = ZonedDateTime.now(clock.withZone(window.zone()));
    if (lane == Lane.STUDENT_KEY) {
      return new Current(new NotebookInteractionRule(window.ownKeyDaily(), InteractionPeriod.DAILY),
          NotebookResetTime.MIDNIGHT, now);
    }
    var effective = settings.effective(courseCohortId, learnerId);
    return new Current(effective.policy().interactions(), effective.rules().reset(), now);
  }

  private InteractionLimitReachedException exhausted(Current current, Lane lane) {
    var resetsAt = current.nextReset();
    long seconds = Duration.between(clock.instant(), resetsAt.toInstant()).getSeconds();
    return new InteractionLimitReachedException(new InteractionLimitReachedException.Reached(current.rule().limit(),
        current.rule().period().name(), lane.name(), resetsAt.toOffsetDateTime()), seconds);
  }

  /** @param rule límite y período
   * @param reset día y hora del reinicio
   * @param now ahora, en la zona del período */
  private record Current(NotebookInteractionRule rule, NotebookResetTime reset, ZonedDateTime now) {
    Slot slot(UUID courseCohortId, UUID learnerId, Lane lane) {
      return new Slot(courseCohortId, learnerId, rule.period().name(),
          reset.periodStart(rule.period(), now).toLocalDate(), lane);
    }

    ZonedDateTime nextReset() {
      return reset.nextReset(rule.period(), now);
    }
  }

  /** @param zone zona en la que empieza cada período
   * @param ownKeyDaily techo diario antiabuso con la key propia */
  public record Window(ZoneId zone, int ownKeyDaily) { }
}
