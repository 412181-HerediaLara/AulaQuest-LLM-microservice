package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatAllowance;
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
 * por curso, alumno y período, y restablecido en la zona horaria del servicio. */
@Service
public class NotebookInteractionAllowance implements AgentChatAllowance {
  /** Regla de cada curso. */
  private final NotebookCourseSettingsService settings;
  /** Interacciones usadas. */
  private final InteractionUsagePort usage;
  /** Reloj del período. */
  private final Clock clock;
  /** Zona en la que empieza cada período. */
  private final ZoneId zone;

  /** @param settingsParam regla de cada curso
   * @param usageParam interacciones usadas
   * @param clockParam reloj del período
   * @param zoneParam zona en la que empieza cada período */
  @Autowired
  public NotebookInteractionAllowance(NotebookCourseSettingsService settingsParam, InteractionUsagePort usageParam,
      Clock clockParam, @Value("${llm.agent.notebook.reset-zone:America/Argentina/Cordoba}") String zoneParam) {
    this(settingsParam, usageParam, clockParam, ZoneId.of(zoneParam));
  }

  /** @param settingsParam regla de cada curso
   * @param usageParam interacciones usadas
   * @param clockParam reloj del período
   * @param zoneParam zona en la que empieza cada período */
  public NotebookInteractionAllowance(NotebookCourseSettingsService settingsParam, InteractionUsagePort usageParam,
      Clock clockParam, ZoneId zoneParam) {
    this.settings = settingsParam;
    this.usage = usageParam;
    this.clock = clockParam;
    this.zone = zoneParam;
  }

  /** {@inheritDoc} */
  @Override
  public void ensureAvailable(UUID courseCohortId, UUID learnerId) {
    var rule = rule(courseCohortId);
    LocalDate today = today();
    if (usage.used(courseCohortId, learnerId, rule.period().start(today)) >= rule.limit()) {
      throw exhausted(rule, today);
    }
  }

  /** {@inheritDoc} */
  @Override
  public LocalDate consume(UUID courseCohortId, UUID learnerId) {
    var rule = rule(courseCohortId);
    LocalDate today = today();
    LocalDate start = rule.period().start(today);
    if (!usage.consume(courseCohortId, learnerId, start, rule.limit())) {
      throw exhausted(rule, today);
    }
    return start;
  }

  /** {@inheritDoc} */
  @Override
  public void release(UUID courseCohortId, UUID learnerId, LocalDate charged) {
    if (charged != null) {
      usage.release(courseCohortId, learnerId, charged);
    }
  }

  /** {@inheritDoc} */
  @Override
  public Usage usage(UUID courseCohortId, UUID learnerId) {
    var rule = rule(courseCohortId);
    LocalDate today = today();
    int used = usage.used(courseCohortId, learnerId, rule.period().start(today));
    return new Usage(rule.limit(), used, rule.period().name(), rule.period().nextReset(today, zone).toOffsetDateTime());
  }

  private NotebookInteractionRule rule(UUID courseCohortId) {
    return settings.policy(courseCohortId).interactions();
  }

  private LocalDate today() {
    return LocalDate.now(clock.withZone(zone));
  }

  private InteractionLimitReachedException exhausted(NotebookInteractionRule rule, LocalDate today) {
    var resetsAt = rule.period().nextReset(today, zone);
    long seconds = Duration.between(clock.instant(), resetsAt.toInstant()).getSeconds();
    return new InteractionLimitReachedException(rule.limit(), rule.period().name(), resetsAt.toOffsetDateTime(),
        seconds);
  }
}
