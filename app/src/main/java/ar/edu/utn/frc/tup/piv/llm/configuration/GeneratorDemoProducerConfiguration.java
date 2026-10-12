package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.FakeOnlyQuestionModel;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.GatewayQuestionModel;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Productor {@code demo} del generador: el flujo del productor real con
 * material en memoria y solo el proveedor fake, para que un equipo consumidor
 * pruebe la conexión sin RAG ni modelo real. Solo existe con el trabajo de
 * generación encendido y {@code llm.generator.jobs.producer=demo}. No exige el
 * control por cohorte, a diferencia del real, porque no consume modelo.
 */
@Configuration
@GenerationJobsEnabled
@ConditionalOnProperty(prefix = "llm.generator.jobs", name = "producer", havingValue = "demo")
public class GeneratorDemoProducerConfiguration {

  /** Registro del arranque. */
  private static final Logger LOG =
      LoggerFactory.getLogger(GeneratorDemoProducerConfiguration.class);

  /** Cantidad de materiales que admite el modo demo: el de memoria. */
  private static final int MAX_MATERIAL_PORTS = 1;

  /**
   * Modelo del generador por el AI Gateway, solo con el proveedor fake.
   * @param configs modelo asignado por función
   * @param deployments despliegues de modelo
   * @param adapter puerto runtime del proveedor
   * @param executor decorador común del AI Gateway
   * @return modelo que rechaza todo proveedor que no sea fake
   */
  @Bean
  FakeOnlyQuestionModel demoQuestionModel(
      FunctionModelConfigRepository configs,
      ModelDeploymentRepository deployments,
      ModelInvocationPort adapter,
      GatewayExecutor executor) {
    return new FakeOnlyQuestionModel(
        configs, deployments, new GatewayQuestionModel(configs, deployments, adapter, executor));
  }

  /**
   * Verifica al arrancar lo que el productor demo necesita, con mensaje claro.
   * @param material puertos de material registrados
   * @param environment entorno con perfiles y propiedades
   * @return marca de que las precondiciones se verificaron
   */
  @Bean
  DemoProducerGuard demoProducerGuard(
      ObjectProvider<GeneratorMaterialPort> material, Environment environment) {
    List<GeneratorMaterialPort> ports = material.stream().toList();
    if (ports.isEmpty()) {
      throw new IllegalStateException(
          "llm.generator.jobs.producer=demo exige material en memoria: definí"
              + " llm.generator.demo-material.path");
    }
    if (ports.size() > MAX_MATERIAL_PORTS) {
      throw new IllegalStateException(
          "llm.generator.jobs.producer=demo no admite el material del RAG: dejá"
              + " llm.generator.material.source vacío y usá solo"
              + " llm.generator.demo-material.path");
    }
    boolean fakeEnabled =
        environment.getProperty("llm.provider.fake.enabled", Boolean.class, false);
    if (!fakeEnabled || !environment.acceptsProfiles(Profiles.of("dev", "test"))) {
      throw new IllegalStateException(
          "llm.generator.jobs.producer=demo exige el proveedor fake: perfil dev (o test) y"
              + " llm.provider.fake.enabled=true");
    }
    LOG.warn(
        "llm.generator.jobs.producer=demo: material de prueba y modelo falso,"
            + " el contenido no es real");
    return new DemoProducerGuard();
  }

  /** Marca de que el productor demo arrancó con sus precondiciones cumplidas. */
  record DemoProducerGuard() { }
}
