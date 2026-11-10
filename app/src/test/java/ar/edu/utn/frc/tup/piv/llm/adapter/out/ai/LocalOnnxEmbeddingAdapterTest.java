package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.FixedModelEmbeddingService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.EmbeddingInputType;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;

/** El embedding de ayuda usa el ONNX local sin fila, credencial ni key. */
class LocalOnnxEmbeddingAdapterTest {
  private static final String MODEL = "multilingual-e5-base";

  private final ModelDeploymentSummary fixed =
      new ModelDeploymentSummary(UUID.randomUUID(), "onnx-local", MODEL, null, "ENABLED");
  private AiProviderAdapter onnx;
  private LocalOnnxEmbeddingAdapter adapter;

  @BeforeEach
  void setUp() {
    onnx = mock(AiProviderAdapter.class);
    when(onnx.descriptor()).thenReturn(new ProviderDescriptor("onnx-local", "ONNX", "1", List.of(), null));
    // Registry real, con el control de direcciones de producción.
    adapter = new LocalOnnxEmbeddingAdapter(
        new ProviderRegistry(List.of(onnx)), Optional.of(new FakeEmbeddingAdapter()));
  }

  @Test
  void aQuestionIsEmbeddedAsQueryWithAnEmptyCredentialAndWithoutTouchingTheDatabase() {
    when(onnx.embed(any(), any())).thenReturn(new ProviderEmbeddings(List.of(new float[768]), 7));

    var result = adapter.embedQuery(fixed, "hola");

    assertThat(result.vector()).hasSize(768);
    assertThat(result.provider()).isEqualTo("onnx-local");
    assertThat(result.model()).isEqualTo(MODEL);
    assertThat(result.inputTokens()).isEqualTo(7);
    var material = ArgumentCaptor.forClass(ProviderCredentialMaterial.class);
    var request = ArgumentCaptor.forClass(ProviderEmbeddingRequest.class);
    verify(onnx).embed(material.capture(), request.capture());
    assertThat(material.getValue().configuration()).isEmpty();
    assertThat(material.getValue().secrets()).isEmpty();
    assertThat(request.getValue().inputType()).isEqualTo(EmbeddingInputType.QUERY);
    assertThat(request.getValue().modelId()).isEqualTo(MODEL);
  }

  @Test
  void documentsAreEmbeddedAsDocumentsAndTheBatchTokensCountOnce() {
    when(onnx.embed(any(), any()))
        .thenReturn(new ProviderEmbeddings(List.of(new float[768], new float[768]), 11));

    var results = adapter.embedDocuments(fixed, List.of("a", "b"));

    assertThat(results).extracting(r -> r.inputTokens()).containsExactly(11, 0);
    assertThat(results).extracting(r -> r.modelKey()).containsOnly("onnx-local:" + MODEL);
    var request = ArgumentCaptor.forClass(ProviderEmbeddingRequest.class);
    verify(onnx).embed(any(), request.capture());
    assertThat(request.getValue().inputType()).isEqualTo(EmbeddingInputType.DOCUMENT);
  }

  @Test
  void unsupportedProviderIsRejectedForQueriesAndDocuments() {
    var unsupported = new ModelDeploymentSummary(
        UUID.randomUUID(), " GroQ ", MODEL, null, "ENABLED");

    assertThatThrownBy(() -> adapter.embedQuery(unsupported, "hola"))
        .isInstanceOf(ModelUnavailableException.class)
        .hasMessageContaining("llm.help.embedding.provider")
        .hasMessageContaining("solo se admite onnx-local");
    assertThatThrownBy(() -> adapter.embedDocuments(unsupported, List.of("a")))
        .isInstanceOf(ModelUnavailableException.class)
        .hasMessageContaining("llm.help.embedding.provider")
        .hasMessageContaining("solo se admite onnx-local");
    verify(onnx, never()).embed(any(), any());
  }

  @Test
  void normalizedLocalProviderEmbedsQueriesAndDocuments() {
    var local = new ModelDeploymentSummary(
        UUID.randomUUID(), " ONNX-LOCAL ", MODEL, null, "ENABLED");
    when(onnx.embed(any(), any())).thenReturn(new ProviderEmbeddings(List.of(new float[768]), 1));

    assertThat(adapter.embedQuery(local, "hola").provider()).isEqualTo("onnx-local");
    assertThat(adapter.embedDocuments(local, List.of("a"))).hasSize(1);
  }

  @Test
  void aProviderThatIsNotInstalledBecomesAClearModelUnavailable() {
    var empty = new LocalOnnxEmbeddingAdapter(new ProviderRegistry(List.of()), Optional.empty());

    assertThatThrownBy(() -> empty.embedQuery(fixed, "hola"))
        .isInstanceOf(ModelUnavailableException.class)
        .hasMessageContaining("LLM_ONNX_LOCAL_ENABLED");
    assertThatThrownBy(() -> empty.embedDocuments(fixed, List.of("a")))
        .isInstanceOf(ModelUnavailableException.class);
  }

  @Test
  void otherProviderFailuresAreNotHidden() {
    var failure = new ProviderException("MODEL_NOT_AVAILABLE", "no cargado");
    when(onnx.embed(any(), any())).thenThrow(failure);

    assertThatThrownBy(() -> adapter.embedQuery(fixed, "hola")).isSameAs(failure);
  }

  @Test
  void aWrongNumberOfVectorsIsRejected() {
    when(onnx.embed(any(), any())).thenReturn(new ProviderEmbeddings(List.of(new float[768]), 0));

    assertThatThrownBy(() -> adapter.embedDocuments(fixed, List.of("a", "b")))
        .isInstanceOf(InvalidEmbeddingException.class);
  }

  @Test
  void theModelIsAlwaysChosenByTheCaller() {
    assertThat(adapter.provider()).isEqualTo("onnx-local");
    assertThat(adapter.model()).isEqualTo("deployment-selected");
    assertThatThrownBy(() -> adapter.embed("x")).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> adapter.embedBatch(List.of("x"))).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aFakeProviderUsesTheFakeAdapterAndNeverTheOnnxProvider() {
    var fakeDeployment = new ModelDeploymentSummary(UUID.randomUUID(), "fake", MODEL, null, "ENABLED");

    var query = adapter.embedQuery(fakeDeployment, "hola");
    var documents = adapter.embedDocuments(fakeDeployment, List.of("a", "b"));

    assertThat(query.vector()).hasSize(768);
    assertThat(query.modelKey()).isEqualTo("fake:" + MODEL);
    assertThat(documents).hasSize(2).extracting(r -> r.modelKey()).containsOnly("fake:" + MODEL);
    verify(onnx, never()).embed(any(), any());
  }

  @Test
  void aFakeProviderWithoutTheFakeAdapterIsUnavailable() {
    var withoutFake = new LocalOnnxEmbeddingAdapter(new ProviderRegistry(List.of(onnx)), Optional.empty());
    var fakeDeployment = new ModelDeploymentSummary(UUID.randomUUID(), "fake", MODEL, null, "ENABLED");

    assertThatThrownBy(() -> withoutFake.embedQuery(fakeDeployment, "hola"))
        .isInstanceOf(ModelUnavailableException.class);
    verify(onnx, never()).embed(any(), any());
  }

  @Test
  void springInjectsTheLocalPortIntoHelpEmbeddingAndKeepsThePrimaryForOrganizations() {
    when(onnx.embed(any(), any())).thenReturn(new ProviderEmbeddings(List.of(new float[768]), 1));
    var deployments = mock(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    try (var context = new AnnotationConfigApplicationContext()) {
      context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
          "llm.help.embedding.provider", "onnx-local", "llm.provider.onnx-local.model-id", MODEL)));
      context.registerBean(PropertySourcesPlaceholderConfigurer.class,
          PropertySourcesPlaceholderConfigurer::new, (BeanDefinition d) -> d.setRole(BeanDefinition.ROLE_INFRASTRUCTURE));
      context.registerBean(ProviderRegistry.class, () -> new ProviderRegistry(List.of(onnx)));
      context.registerBean(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.class,
          () -> deployments);
      context.registerBean(ProviderInvocationGateway.class, () -> gateway);
      context.registerBean(ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.class,
          ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor::disabled);
      context.register(LocalOnnxEmbeddingAdapter.class, DeploymentEmbeddingAdapter.class,
          FixedModelEmbeddingService.class);
      context.refresh();

      assertThat(context.getBean(ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort.class))
          .isInstanceOf(DeploymentEmbeddingAdapter.class);
      var help = context.getBean(FixedModelEmbeddingService.class)
          .embedQuery("hola", java.time.Duration.ofSeconds(1));

      assertThat(help.vector()).hasSize(768);
      verify(onnx).embed(any(), any());
      verifyNoInteractions(deployments, gateway);
    }
  }

  @Test
  void theHelpServiceEmbedsThroughTheLocalPortWithNoDeploymentRow() {
    when(onnx.embed(any(), any())).thenReturn(new ProviderEmbeddings(List.of(new float[768]), 3));
    var service = new FixedModelEmbeddingService(adapter, "onnx-local", MODEL);

    assertThat(service.embedQuery("hola", java.time.Duration.ofSeconds(1)).vector()).hasSize(768);
    assertThat(service.embedBatch(List.of("a"), java.time.Duration.ofSeconds(1))).hasSize(1);
  }
}
