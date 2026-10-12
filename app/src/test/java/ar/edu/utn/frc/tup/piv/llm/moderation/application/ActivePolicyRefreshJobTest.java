package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ReloadableSeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/** MOD-H10a: el job existe por defecto y se apaga con llm.moderation.policy.refresh-enabled=false. */
class ActivePolicyRefreshJobTest {

  private final ApplicationContextRunner runner = new ApplicationContextRunner()
      .withBean(ActivePolicyReloader.class, () -> new ActivePolicyReloader(
          Optional::empty, new ReloadableSeverityClassifier(new SeverityClassifier(Map.of()))))
      .withUserConfiguration(ActivePolicyRefreshJob.class);

  @Test
  void isRegisteredByDefaultAndWhenEnabled() {
    runner.run(context -> assertThat(context).hasSingleBean(ActivePolicyRefreshJob.class));
    runner.withPropertyValues("llm.moderation.policy.refresh-enabled=true")
        .run(context -> assertThat(context).hasSingleBean(ActivePolicyRefreshJob.class));
  }

  @Test
  void isNotRegisteredWhenSwitchedOff() {
    runner.withPropertyValues("llm.moderation.policy.refresh-enabled=false")
        .run(context -> assertThat(context).doesNotHaveBean(ActivePolicyRefreshJob.class));
  }

  @Test
  void bothEntryPointsDelegateToTheReloaderAndSurviveAnEmptyTable() {
    runner.run(context -> {
      ActivePolicyRefreshJob job = context.getBean(ActivePolicyRefreshJob.class);
      job.loadAtStartup();
      job.refresh();
      assertThat(context).hasNotFailed();
    });
  }
}
