package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationEvidencePurgeJob;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationPurgeService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationRetentionPolicyService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationAppealUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationIncidentQueryUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationIncidentResolveUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationIncidentRepositoryPort;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * EP-08 / TEC-01: the human loop belongs to chat (E-7). Its endpoints stay in the code as plan B, but are only
 * registered with {@code llm.moderation.human-loop.enabled=true}. The evidence purge is not part of the switch:
 * while the v1.1 decision flow still stores message text, the purge must keep running.
 */
class ModerationHumanLoopFlagTest {

  private static final List<Class<?>> HUMAN_LOOP_ENDPOINTS = List.of(
      ModerationAppealController.class,
      ModerationIncidentQueryController.class,
      ModerationIncidentResolveController.class,
      ModerationRetentionPolicyController.class);

  private final ApplicationContextRunner runner = new ApplicationContextRunner()
      .withBean(ModerationAppealUseCase.class, () -> mock(ModerationAppealUseCase.class))
      .withBean(ModerationIncidentQueryUseCase.class, () -> mock(ModerationIncidentQueryUseCase.class))
      .withBean(ModerationIncidentResolveUseCase.class, () -> mock(ModerationIncidentResolveUseCase.class))
      .withBean(ModerationIncidentRepositoryPort.class, () -> mock(ModerationIncidentRepositoryPort.class))
      .withBean(ModerationCourseAuthorization.class, () -> mock(ModerationCourseAuthorization.class))
      .withBean(ModerationRetentionPolicyService.class, () -> mock(ModerationRetentionPolicyService.class))
      .withBean(ModerationPurgeService.class, () -> mock(ModerationPurgeService.class))
      .withUserConfiguration(HUMAN_LOOP_ENDPOINTS.toArray(Class[]::new))
      .withUserConfiguration(ModerationEvidencePurgeJob.class);

  @Test
  void humanLoopIsNotRegisteredByDefault() {
    runner.run(context -> HUMAN_LOOP_ENDPOINTS.forEach(type ->
        assertThat(context).as(type.getSimpleName()).doesNotHaveBean(type)));
  }

  @Test
  void humanLoopIsRegisteredWhenPlanBTurnsItOn() {
    runner.withPropertyValues("llm.moderation.human-loop.enabled=true")
        .run(context -> HUMAN_LOOP_ENDPOINTS.forEach(type ->
            assertThat(context).as(type.getSimpleName()).hasSingleBean(type)));
  }

  /** Must fail if the purge goes behind the switch while stored text would never be purged. */
  @Test
  void evidencePurgeKeepsRunningWithTheHumanLoopOff() {
    runner.run(context -> assertThat(context).hasSingleBean(ModerationEvidencePurgeJob.class));
  }

  /** The key application.yml defines (MODERATION_RETENTION_ENABLED) must switch the purge off. */
  @Test
  void purgeJobHonoursTheRetentionSwitchOfApplicationYml() {
    runner.withPropertyValues("llm.moderation.retention.enabled=false")
        .run(context -> assertThat(context).doesNotHaveBean(ModerationEvidencePurgeJob.class));
  }

  /** The legacy key keeps working and wins over the yml key, like the cron and the retention days. */
  @Test
  void purgeJobHonoursTheLegacyRetentionSwitch() {
    runner.withPropertyValues("moderation.retention.enabled=false", "llm.moderation.retention.enabled=true")
        .run(context -> assertThat(context).doesNotHaveBean(ModerationEvidencePurgeJob.class));
  }
}
