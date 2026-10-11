package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.configuration.RealProducerMembershipGuardConfiguration.RealProducerMembershipGuard;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class RealProducerMembershipGuardTest {

  private static final String JOBS = "llm.generator.jobs.enabled=true";
  private static final String REAL = "llm.generator.jobs.producer=real";
  private static final String MEMBERSHIP_OFF = "llm.generator.require-membership=false";

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(RealProducerMembershipGuardConfiguration.class);

  @Test
  void startsWithRealProducerWhenMembershipControlIsOn() {
    runner
        .withPropertyValues(JOBS, REAL, "llm.generator.require-membership=true")
        .run(context -> assertThat(context).hasSingleBean(RealProducerMembershipGuard.class));
  }

  @Test
  void startsWithRealProducerWhenMembershipControlIsLeftAtItsDefault() {
    runner
        .withPropertyValues(JOBS, REAL)
        .run(context -> assertThat(context).hasSingleBean(RealProducerMembershipGuard.class));
  }

  @Test
  void refusesToStartWithRealProducerAndMembershipControlOff() {
    runner
        .withPropertyValues(JOBS, REAL, MEMBERSHIP_OFF)
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(IllegalStateException.class)
                  .hasMessageContaining("producer=real")
                  .hasMessageContaining("require-membership=true");
            });
  }

  @Test
  void doesNotApplyToTheSimulatedProducer() {
    runner
        .withPropertyValues(JOBS, "llm.generator.jobs.producer=simulated", MEMBERSHIP_OFF)
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context).doesNotHaveBean(RealProducerMembershipGuard.class);
            });
  }

  @Test
  void doesNotApplyWhenTheGenerationJobsAreOff() {
    runner
        .withPropertyValues(REAL, MEMBERSHIP_OFF)
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context).doesNotHaveBean(RealProducerMembershipGuard.class);
            });
  }
}
