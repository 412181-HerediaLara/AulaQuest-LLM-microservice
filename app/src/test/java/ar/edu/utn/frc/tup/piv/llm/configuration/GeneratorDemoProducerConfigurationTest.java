package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.FakeOnlyQuestionModel;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.configuration.RealProducerMembershipGuardConfiguration.RealProducerMembershipGuard;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GeneratorDemoProducerConfigurationTest {

  private static final String JOBS = "llm.generator.jobs.enabled=true";
  private static final String DEMO = "llm.generator.jobs.producer=demo";
  private static final String FAKE = "llm.provider.fake.enabled=true";
  private static final String DEV = "spring.profiles.active=dev";
  private static final String MEMBERSHIP_OFF = "llm.generator.require-membership=false";

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(
              GeneratorDemoProducerConfiguration.class,
              RealProducerMembershipGuardConfiguration.class)
          .withBean(FunctionModelConfigRepository.class, () -> mock(FunctionModelConfigRepository.class))
          .withBean(ModelDeploymentRepository.class, () -> mock(ModelDeploymentRepository.class))
          .withBean(ModelInvocationPort.class, () -> mock(ModelInvocationPort.class))
          .withBean(GatewayExecutor.class, () -> mock(GatewayExecutor.class));

  private ApplicationContextRunner withMaterial(ApplicationContextRunner base, String... names) {
    ApplicationContextRunner result = base;
    for (String name : names) {
      result = result.withBean(name, GeneratorMaterialPort.class, () -> mock(GeneratorMaterialPort.class));
    }
    return result;
  }

  @Test
  void startsWithDemoProducerFakeProviderAndOneMaterialEvenWithMembershipControlOff() {
    withMaterial(runner, "demoMaterial")
        .withPropertyValues(JOBS, DEMO, FAKE, DEV, MEMBERSHIP_OFF)
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context).hasSingleBean(FakeOnlyQuestionModel.class);
              assertThat(context).doesNotHaveBean(RealProducerMembershipGuard.class);
            });
  }

  @Test
  void acceptsTheTestProfileToo() {
    withMaterial(runner, "demoMaterial")
        .withPropertyValues(JOBS, DEMO, FAKE, "spring.profiles.active=test")
        .run(context -> assertThat(context).hasNotFailed());
  }

  @Test
  void failsWithAClearMessageWhenThereIsNoMaterial() {
    runner
        .withPropertyValues(JOBS, DEMO, FAKE, DEV)
        .run(context -> assertFailureMentions(context, "producer=demo", "demo-material.path"));
  }

  @Test
  void failsWithAClearMessageWhenRagAndDemoMaterialAreBothRegistered() {
    withMaterial(runner, "demoMaterial", "ragMaterial")
        .withPropertyValues(JOBS, DEMO, FAKE, DEV)
        .run(context -> assertFailureMentions(context, "producer=demo", "material.source"));
  }

  @Test
  void theMaterialMessageComesBeforeAnyBeanThatInjectsASingleMaterial() {
    // Con dos materiales, un bean que pide uno solo fallaría con un error genérico de Spring si el
    // chequeo corriera después de crearlo.
    withMaterial(runner, "demoMaterial", "ragMaterial")
        .withBean(SingleMaterialConsumer.class)
        .withPropertyValues(JOBS, DEMO, FAKE, DEV)
        .run(context -> assertFailureMentions(context, "producer=demo", "material.source"));
  }

  @Test
  void failsWhenTheFakeProviderIsNotEnabled() {
    withMaterial(runner, "demoMaterial")
        .withPropertyValues(JOBS, DEMO, DEV)
        .run(context -> assertFailureMentions(context, "producer=demo", "llm.provider.fake.enabled"));
  }

  @Test
  void failsWhenTheDevOrTestProfileIsMissing() {
    withMaterial(runner, "demoMaterial")
        .withPropertyValues(JOBS, DEMO, FAKE)
        .run(context -> assertFailureMentions(context, "producer=demo", "perfil dev"));
  }

  @Test
  void doesNotApplyToTheRealOrSimulatedProducersNorWithJobsOff() {
    withMaterial(runner, "demoMaterial")
        .withPropertyValues(JOBS, "llm.generator.jobs.producer=simulated", MEMBERSHIP_OFF)
        .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(FakeOnlyQuestionModel.class));
    withMaterial(runner, "demoMaterial")
        .withPropertyValues(JOBS, "llm.generator.jobs.producer=real")
        .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(FakeOnlyQuestionModel.class));
    withMaterial(runner, "demoMaterial")
        .withPropertyValues(DEMO, FAKE, DEV)
        .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(FakeOnlyQuestionModel.class));
  }

  @Test
  void realProducerStillRefusesToStartWithMembershipControlOff() {
    withMaterial(runner, "demoMaterial")
        .withPropertyValues(JOBS, "llm.generator.jobs.producer=real", MEMBERSHIP_OFF)
        .run(context -> assertFailureMentions(context, "producer=real", "require-membership=true"));
  }

  private static void assertFailureMentions(
      AssertableApplicationContext context, String first, String second) {
    assertThat(context).hasFailed();
    // Un BeanFactoryPostProcessor falla sin envoltorio; los beans, con una cadena de causas.
    Throwable root = context.getStartupFailure();
    while (root.getCause() != null) {
      root = root.getCause();
    }
    assertThat(root)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(first)
        .hasMessageContaining(second);
  }

  /** Bean de prueba que, como los servicios reales, inyecta un único material. */
  static final class SingleMaterialConsumer {
    SingleMaterialConsumer(GeneratorMaterialPort material) {
      assertThat(material).isNotNull();
    }
  }
}
