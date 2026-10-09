package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Profile;

import static org.assertj.core.api.Assertions.assertThat;

class ReplayModerationConfigTest {

    @Test
    void theConfigurationOnlyExistsUnderTheModeracionFakeProfile() {
        assertThat(ReplayModerationConfig.class.getAnnotation(Profile.class).value()).containsExactly("moderacion-fake");
        assertThat(ReplayModerationConfig.PROFILE).isEqualTo("moderacion-fake");
    }

    @Test
    void itBuildsBothClassifiersFromTheVersionedFiles() {
        ReplayClassifiers replay = new ReplayModerationConfig().replayClassifiers();

        assertThat(replay.all()).extracting(ModerationClassifierPort::providerId)
                .containsExactly("llama-guard", "omni-moderation");
    }

    @Test
    void theStartupWarningDoesNotFail() {
        SmartInitializingSingleton warning = new ReplayModerationConfig().replayProfileWarning();

        warning.afterSingletonsInstantiated();
    }
}
