package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.QuestionModelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;

/**
 * Modelo del productor {@code demo}: delega en el del AI Gateway solo si el
 * despliegue asignado a la función generador es del proveedor {@code fake}.
 * Chequea antes de delegar, así un proveedor real nunca recibe la llamada ni
 * gasta tokens por una asignación equivocada.
 */
public final class FakeOnlyQuestionModel implements QuestionModelPort {

  /** Qué modelo atiende cada función. */
  private final FunctionModelConfigRepository configs;
  /** Despliegues de modelo. */
  private final ModelDeploymentRepository deployments;
  /** Modelo que pasa por el AI Gateway. */
  private final QuestionModelPort delegate;

  /**
   * Crea el modelo solo-fake.
   *
   * @param configsParam modelo asignado por función
   * @param deploymentsParam despliegues de modelo
   * @param delegateParam modelo que pasa por el AI Gateway
   */
  public FakeOnlyQuestionModel(
      FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam,
      QuestionModelPort delegateParam) {
    this.configs = configsParam;
    this.deployments = deploymentsParam;
    this.delegate = delegateParam;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException si generator no tiene modelo asignado, el
   *     despliegue ya no existe o no es del proveedor {@code fake}
   */
  @Override
  public ModelInvocationResult ask(String systemPrompt, String userPrompt) {
    requireFakeDeployment();
    return delegate.ask(systemPrompt, userPrompt);
  }

  private void requireFakeDeployment() {
    var config =
        configs
            .find(ModelFunction.GENERATOR)
            .orElseThrow(
                () -> new IllegalStateException("La función generator no tiene modelo asignado"));
    var deployment =
        deployments
            .byId(config.modelDeploymentId())
            .orElseThrow(
                () -> new IllegalStateException("El despliegue asignado a generator ya no existe"));
    if (!FakeProviderAdapter.PROVIDER_KEY.equalsIgnoreCase(deployment.provider())) {
      throw new IllegalStateException(
          "llm.generator.jobs.producer=demo solo admite el proveedor fake en la función"
              + " generator; tiene asignado: "
              + deployment.provider());
    }
  }
}
