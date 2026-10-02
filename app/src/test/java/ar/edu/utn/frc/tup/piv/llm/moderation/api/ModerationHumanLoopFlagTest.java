package ar.edu.utn.frc.tup.piv.llm.moderation.api;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * EP-08 / TEC-01: the human loop belongs to chat (E-7). Its endpoints and the purge job stay in the code as
 * plan B, but are only registered with {@code llm.moderation.human-loop.enabled=true}.
 */
@SuppressWarnings("deprecation")
class ModerationHumanLoopFlagTest {

    private static final List<Class<?>> HUMAN_LOOP_BEANS = List.of(
            ModerationAppealController.class,
            ModerationIncidentQueryController.class,
            ModerationIncidentResolveController.class,
            ModerationRetentionPolicyController.class,
            ModerationEvidencePurgeJob.class);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(ModerationAppealUseCase.class, () -> mock(ModerationAppealUseCase.class))
            .withBean(ModerationIncidentQueryUseCase.class, () -> mock(ModerationIncidentQueryUseCase.class))
            .withBean(ModerationIncidentResolveUseCase.class, () -> mock(ModerationIncidentResolveUseCase.class))
            .withBean(ModerationIncidentRepositoryPort.class, () -> mock(ModerationIncidentRepositoryPort.class))
            .withBean(ModerationCourseAuthorization.class, () -> mock(ModerationCourseAuthorization.class))
            .withBean(ModerationRetentionPolicyService.class, () -> mock(ModerationRetentionPolicyService.class))
            .withBean(ModerationPurgeService.class, () -> mock(ModerationPurgeService.class))
            .withUserConfiguration(HUMAN_LOOP_BEANS.toArray(Class[]::new));

    @Test
    void humanLoopIsNotRegisteredByDefault() {
        runner.run(context -> HUMAN_LOOP_BEANS.forEach(type ->
                assertThat(context).as(type.getSimpleName()).doesNotHaveBean(type)));
    }

    @Test
    void humanLoopIsRegisteredWhenPlanBTurnsItOn() {
        runner.withPropertyValues("llm.moderation.human-loop.enabled=true")
                .run(context -> HUMAN_LOOP_BEANS.forEach(type ->
                        assertThat(context).as(type.getSimpleName()).hasSingleBean(type)));
    }

    @Test
    void purgeJobStillHonoursTheRetentionSwitch() {
        runner.withPropertyValues("llm.moderation.human-loop.enabled=true", "moderation.retention.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(ModerationEvidencePurgeJob.class));
    }
}
