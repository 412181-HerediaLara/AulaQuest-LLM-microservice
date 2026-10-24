package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ChallengeEnablementDisabledException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeCalibrationAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeEnablementPort;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Verifies that challenge enablement never falls back to a local mock. */
class ChallengeEnablementProfileTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(
              MockChallengeEnablementAdapter.class, DisabledChallengeEnablementAdapter.class)
          .withBean(
              ChallengeCalibrationAssignmentPort.class,
              () -> mock(ChallengeCalibrationAssignmentPort.class));

  @Test
  void defaultAndProductionProfilesUseTheFailClosedAdapter() {
    for (String profile : new String[] {"default", "prod"}) {
      runner
          .withPropertyValues("spring.profiles.active=" + profile)
          .run(
              context -> {
                assertThat(context).hasNotFailed();
                assertThat(context).doesNotHaveBean(MockChallengeEnablementAdapter.class);
                assertThat(context).hasSingleBean(DisabledChallengeEnablementAdapter.class);
                assertThat(context).hasSingleBean(ChallengeEnablementPort.class);
              });
    }
  }

  @Test
  void devAndTestProfilesKeepTheMockAdapter() {
    for (String profile : new String[] {"dev", "test"}) {
      runner
          .withPropertyValues("spring.profiles.active=" + profile)
          .run(
              context -> {
                assertThat(context).hasNotFailed();
                assertThat(context).hasSingleBean(MockChallengeEnablementAdapter.class);
                assertThat(context).doesNotHaveBean(DisabledChallengeEnablementAdapter.class);
                assertThat(context).hasSingleBean(ChallengeEnablementPort.class);
              });
    }
  }

  @Test
  void disabledAdapterRejectsBeforeAnyLocalMutation() {
    runner
        .withPropertyValues("spring.profiles.active=prod")
        .run(
            context -> {
              ChallengeEnablementPort adapter = context.getBean(ChallengeEnablementPort.class);

              assertThatThrownBy(() -> adapter.enable(UUID.randomUUID(), UUID.randomUUID()))
                  .isInstanceOf(ChallengeEnablementDisabledException.class)
                  .hasMessageContaining("owning service contract");
            });
  }
}
