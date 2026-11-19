package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ResolvedDeploymentUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.EmbeddingInputType;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import java.util.List;
import java.util.Optional;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/** {@link EmbeddingPort} de runtime (ADR-023): despacha al proveedor del
 * despliegue asignado a la función embedding, igual que {@link
 * LangChain4jModelAdapter} para texto. El proveedor {@code fake} se resuelve
 * con {@link FakeEmbeddingAdapter}, que solo existe con los perfiles
 * {@code dev}/{@code test}: fuera de ellos, una asignación {@code fake} que
 * haya quedado en la base falla explícito en vez de devolver vectores falsos. */
@Primary
@Component
public class DeploymentEmbeddingAdapter implements EmbeddingPort {
  /** Clave del proveedor fake, resuelto sin pasar por el SPI. */
  private static final String FAKE_PROVIDER = "fake";

  /** Valor de {@link #provider()} y {@link #model()}: se eligen por despliegue. */
  private static final String DEPLOYMENT_SELECTED = "deployment-selected";

  /** Despliegues de modelo y sus credenciales. */
  private final ProviderCredentialRepository deployments;

  /** Invoca al proveedor seleccionado. */
  private final ProviderInvocationGateway gateway;

  /** Vectores determinísticos para despliegues del proveedor fake; vacío
   * fuera de los perfiles dev/test. */
  private final Optional<FakeEmbeddingAdapter> fakeAdapter;

  /** @param deploymentsParam repositorio de despliegues y credenciales
   * @param gatewayParam gateway de invocación de proveedores
   * @param fakeParam adaptador determinístico para el proveedor fake, si el
   *     perfil activo lo registra */
  public DeploymentEmbeddingAdapter(
      ProviderCredentialRepository deploymentsParam,
      ProviderInvocationGateway gatewayParam,
      Optional<FakeEmbeddingAdapter> fakeParam) {
    this.deployments = deploymentsParam;
    this.gateway = gatewayParam;
    this.fakeAdapter = fakeParam;
  }

  /** @throws IllegalStateException siempre: sin despliegue no hay proveedor */
  @Override
  public EmbeddingResult embed(String text) {
    throw withoutDeployment();
  }

  /** @throws IllegalStateException siempre: sin despliegue no hay proveedor */
  @Override
  public List<EmbeddingResult> embedBatch(List<String> texts) {
    throw withoutDeployment();
  }

  /** @param deployment despliegue asignado a la función embedding
   * @param text pregunta a vectorizar
   * @return el vector de la pregunta */
  @Override
  public EmbeddingResult embedQuery(ModelDeploymentSummary deployment, String text) {
    if (FAKE_PROVIDER.equals(deployment.provider())) {
      return asDeployment(fake().embed(text), deployment);
    }
    return viaProvider(deployment, List.of(text), EmbeddingInputType.QUERY).get(0);
  }

  /** @param deployment despliegue asignado a la función embedding
   * @param texts chunks a vectorizar
   * @return un vector por chunk, en el mismo orden */
  @Override
  public List<EmbeddingResult> embedDocuments(
      ModelDeploymentSummary deployment, List<String> texts) {
    if (FAKE_PROVIDER.equals(deployment.provider())) {
      return fake().embedBatch(texts).stream().map(result -> asDeployment(result, deployment)).toList();
    }
    return viaProvider(deployment, texts, EmbeddingInputType.DOCUMENT);
  }

  /** @return "deployment-selected": el proveedor real se resuelve por función */
  @Override
  public String provider() {
    return DEPLOYMENT_SELECTED;
  }

  /** @return "deployment-selected": el modelo real se resuelve por función */
  @Override
  public String model() {
    return DEPLOYMENT_SELECTED;
  }

  private List<EmbeddingResult> viaProvider(
      ModelDeploymentSummary summary, List<String> texts, EmbeddingInputType inputType) {
    // Igual que el texto: archivar un candidato no lo apaga para quien ya lo usa.
    var deployment =
        deployments
            .runtimeDeployment(summary.id())
            .orElseThrow(() -> new ResolvedDeploymentUnavailableException(
                ResolvedDeploymentUnavailableException.Reason.DEPLOYMENT_MISSING, summary.id()));
    var credential =
        deployments
            .get(deployment.credentialId())
            .filter(value -> "ACTIVE".equals(value.state()))
            .orElseThrow(() -> new ResolvedDeploymentUnavailableException(
                ResolvedDeploymentUnavailableException.Reason.CREDENTIAL_INACTIVE, summary.id()));
    var reply =
        gateway.embed(
            deployment.id(), credential, new ProviderEmbeddingRequest(deployment.modelId(), texts, inputType));
    if (reply.vectors().size() != texts.size()) {
      throw new InvalidEmbeddingException(
          "El proveedor devolvió "
              + reply.vectors().size()
              + " vectores para "
              + texts.size()
              + " textos");
    }
    // Los tokens que informa el proveedor son del lote entero: van en el primer
    // resultado para que el registro de uso los cuente una sola vez (#3951).
    List<EmbeddingResult> results = new java.util.ArrayList<>(reply.vectors().size());
    for (int i = 0; i < reply.vectors().size(); i++) {
      results.add(
          new EmbeddingResult(
              reply.vectors().get(i),
              deployment.providerKey(),
              deployment.modelId(),
              i == 0 ? reply.inputTokens() : 0));
    }
    return results;
  }

  /** El vector fake se etiqueta con el despliegue asignado, como los de un
   * proveedor real: así el modelo guardado por fragmento coincide con el
   * modelo activo (#3949).
   * @param result vector generado por el proveedor fake
   * @param deployment despliegue de embeddings asignado
   * @return el mismo vector etiquetado con el proveedor y modelo del despliegue */
  private static EmbeddingResult asDeployment(
      EmbeddingResult result, ModelDeploymentSummary deployment) {
    return new EmbeddingResult(result.vector(), deployment.provider(), deployment.modelId());
  }

  private FakeEmbeddingAdapter fake() {
    return fakeAdapter.orElseThrow(
        () ->
            new IllegalStateException(
                "La función embedding está asignada al proveedor fake, que solo existe con los"
                    + " perfiles dev/test: asignale un despliegue real (p. ej. onnx-local)"));
  }

  private static IllegalStateException withoutDeployment() {
    return new IllegalStateException(
        "DeploymentEmbeddingAdapter necesita el despliegue resuelto por EmbeddingInvocationService");
  }
}
