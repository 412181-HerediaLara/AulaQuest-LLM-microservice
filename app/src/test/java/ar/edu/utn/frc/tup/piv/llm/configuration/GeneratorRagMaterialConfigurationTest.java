package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcGeneratorMaterialAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SectionAvailabilityFilter;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.PublicMaterialService;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.SectionAvailabilityGeneratorMaterial;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

class GeneratorRagMaterialConfigurationTest {

  private static final String JOBS = "llm.generator.jobs.enabled=true";
  private static final String SOURCE = "llm.generator.material.source=rag";
  private static final String AVAILABILITY = "llm.rag.section-availability.enabled=";

  private final ApplicationContextRunner runner = new ApplicationContextRunner()
      .withUserConfiguration(GeneratorRagMaterialConfiguration.class)
      .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
      .withBean(SectionAvailabilityFilter.class, SectionAvailabilityFilter::disabled)
      .withBean(PublicMaterialService.class, () -> mock(PublicMaterialService.class));

  @Test
  void withoutTheSourceNoMaterialIsRegistered() {
    runner.run(context -> assertThat(context).doesNotHaveBean(GeneratorMaterialPort.class));
  }

  @Test
  void theAvailabilityFilterIsOffByDefault() {
    runner.withPropertyValues(JOBS, SOURCE).run(context ->
        assertThat(context.getBean(GeneratorMaterialPort.class))
            .isInstanceOf(JdbcGeneratorMaterialAdapter.class));
  }

  @Test
  void theAvailabilityFilterWrapsTheMaterialWhenEnabled() {
    runner.withPropertyValues(JOBS, SOURCE, AVAILABILITY + "true").run(context ->
        assertThat(context.getBean(GeneratorMaterialPort.class))
            .isInstanceOf(SectionAvailabilityGeneratorMaterial.class));
  }

  @Test
  void theMaterialIsNotWrappedWhenExplicitlyDisabled() {
    runner.withPropertyValues(JOBS, SOURCE, AVAILABILITY + "false").run(context ->
        assertThat(context.getBean(GeneratorMaterialPort.class))
            .isInstanceOf(JdbcGeneratorMaterialAdapter.class));
  }
}
