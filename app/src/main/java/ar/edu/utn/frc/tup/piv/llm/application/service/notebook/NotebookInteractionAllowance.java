package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Slot;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatAllowance;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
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
    var rule = rule(courseCohortId, lane);
    LocalDate today = today();
    if (counter.used(slot(courseCohortId, learnerId, rule, today, lane)) >= rule.limit()) {
      throw exhausted(rule, today, lane);
    }
  }

  /** {@inheritDoc} */
  @Override
  public LocalDate consume(UUID courseCohortId, UUID learnerId, Lane lane) {
    var rule = rule(courseCohortId, lane);
    LocalDate today = today();
    LocalDate start = rule.period().start(today);
    if (!counter.consume(slot(courseCohortId, learnerId, rule, today, lane), rule.limit())) {
      throw exhausted(rule, today, lane);
    }
    return start;
  }

  /** {@inheritDoc} */
  @Override
  public void release(UUID courseCohortId, UUID learnerId, Lane lane, LocalDate charged) {
    if (charged != null) {
      counter.release(new Slot(courseCohortId, learnerId, rule(courseCohortId, lane).period().name(), charged, lane));
    }
  }

  /** {@inheritDoc} */
  @Override
  public Usage usage(UUID courseCohortId, UUID learnerId) {
    var rule = rule(courseCohortId, Lane.COURSE);
    LocalDate today = today();
    int used = counter.used(slot(courseCohortId, learnerId, rule, today, Lane.COURSE));
    return new Usage(rule.limit(), used, rule.period().name(),
        rule.period().nextReset(today, window.zone()).toOffsetDateTime());
  }

  private NotebookInteractionRule rule(UUID courseCohortId, Lane lane) {
    return lane == Lane.STUDENT_KEY ? new NotebookInteractionRule(window.ownKeyDaily(), InteractionPeriod.DAILY)
        : settings.policy(courseCohortId).interactions();
  }

  private static Slot slot(UUID courseCohortId, UUID learnerId, NotebookInteractionRule rule, LocalDate today,
      Lane lane) {
    return new Slot(courseCohortId, learnerId, rule.period().name(), rule.period().start(today), lane);
  }

  private LocalDate today() {
    return LocalDate.now(clock.withZone(window.zone()));
  }

  private InteractionLimitReachedException exhausted(NotebookInteractionRule rule, LocalDate today, Lane lane) {
    var resetsAt = rule.period().nextReset(today, window.zone());
    long seconds = Duration.between(clock.instant(), resetsAt.toInstant()).getSeconds();
    return new InteractionLimitReachedException(new InteractionLimitReachedException.Reached(rule.limit(),
        rule.period().name(), lane.name(), resetsAt.toOffsetDateTime()), seconds);
  }

  /** @param zone zona en la que empieza cada período
   * @param ownKeyDaily techo diario antiabuso con la key propia */
  public record Window(ZoneId zone, int ownKeyDaily) { }
}
