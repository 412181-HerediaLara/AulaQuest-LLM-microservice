package ar.edu.utn.frc.tup.piv.llm.provider.onnx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.EmbeddingInputType;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OnnxLocalProviderAdapterTest {
  private static final String MODEL = "multilingual-e5-base";
  private static final ProviderCredentialMaterial CREDENTIAL =
      new ProviderCredentialMaterial("onnx-local", Map.of(), Map.of());

  /** Registra los textos recibidos y devuelve un vector de 768 por texto. */
  private final List<String> received = new ArrayList<>();
  private final TextEmbedder recording =
      texts -> {
        received.addAll(texts);
        return new TextEmbedder.Result(texts.stream().map(text -> new float[768]).toList(), 42);
      };

  private OnnxLocalProviderAdapter adapter(String queryPrefix, String documentPrefix) {
    return new OnnxLocalProviderAdapter(
        new OnnxLocalSettings(MODEL, queryPrefix, documentPrefix), recording);
  }

  @Test
  void describesAProviderWithoutCredentialFields() {
    var descriptor = adapter("query:", "passage:").descriptor();

    assertThat(descriptor.key()).isEqualTo("onnx-local");
    assertThat(descriptor.credentialFields()).isEmpty();
    assertThat(descriptor.capabilities().streaming()).isFalse();
  }

  @Test
  void onlyTheActualInProcessEngineCertifiesTheLoadedModelAsNonBillable() {
    assertThat(adapter("", "").isNonBillableLocalModel(MODEL)).isFalse();
    var engine = org.mockito.Mockito.mock(OnnxTextEmbedder.class);
    var local = new OnnxLocalProviderAdapter(new OnnxLocalSettings(MODEL, "", ""), engine);
    assertThat(local.isNonBillableLocalModel(MODEL)).isTrue();
    assertThat(local.isNonBillableLocalModel("different-model")).isFalse();
  }

  @Test
  void declaresItselfEmbeddingOnlySoItsModelIsNotTakenForChat() {
    assertThat(adapter("", "").embeddingOnly()).isTrue();
  }

  @Test
  void acceptsOnlyItsOwnProviderKey() {
    var adapter = adapter("query:", "passage:");

    adapter.validate(CREDENTIAL);
    assertThatThrownBy(
            () -> adapter.validate(new ProviderCredentialMaterial("gemini", Map.of(), Map.of())))
        .isInstanceOf(ProviderException.class)
        .extracting(error -> ((ProviderException) error).code())
        .isEqualTo("INVALID_CREDENTIAL");
  }

  @Test
  void discoversOnlyTheLoadedModel() {
    var models = adapter("query:", "passage:").discoverModels(CREDENTIAL);

    assertThat(models).singleElement().satisfies(model -> {
      assertThat(model.modelId()).isEqualTo(MODEL);
      assertThat(model.metadata()).containsEntry("runtime", "onnx");
    });
  }

  @Test
  void neverGeneratesText() {
    var invocation =
        new ProviderInvocation(
            MODEL, "hola", new InferenceSettings("v", null, null, null, null, false, 16),
            Duration.ofSeconds(1));

    assertThatThrownBy(() -> adapter("query:", "passage:").invoke(CREDENTIAL, invocation))
        .isInstanceOf(ProviderException.class)
        .extracting(error -> ((ProviderException) error).code())
        .isEqualTo("UNSUPPORTED_OPERATION");
  }

  @Test
  void prefixesQueriesAndDocumentsAsTheE5FamilyExpects() {
    var adapter = adapter("query:", "passage:");

    adapter.embed(CREDENTIAL, new ProviderEmbeddingRequest(MODEL, List.of("¿qué es un BST?"),
        EmbeddingInputType.QUERY));
    var reply = adapter.embed(CREDENTIAL, new ProviderEmbeddingRequest(MODEL,
        List.of("Un BST ordena claves.", "Otro chunk."), EmbeddingInputType.DOCUMENT));

    assertThat(received)
        .containsExactly(
            "query: ¿qué es un BST?", "passage: Un BST ordena claves.", "passage: Otro chunk.");
    assertThat(reply.vectors()).hasSize(2).allSatisfy(vector -> assertThat(vector).hasSize(768));
    assertThat(reply.inputTokens()).isEqualTo(42);
  }

  @Test
  void sendsTheTextAsIsWhenTheModelUsesNoPrefix() {
    var adapter = adapter(" ", null);

    adapter.embed(CREDENTIAL, new ProviderEmbeddingRequest(MODEL, List.of("hola"),
        EmbeddingInputType.QUERY));
    adapter.embed(CREDENTIAL, new ProviderEmbeddingRequest(MODEL, List.of("chau"),
        EmbeddingInputType.DOCUMENT));

    assertThat(received).containsExactly("hola", "chau");
  }

  @Test
  void rejectsAModelThatIsNotLoaded() {
    var request =
        new ProviderEmbeddingRequest("otro-modelo", List.of("x"), EmbeddingInputType.QUERY);

    assertThatThrownBy(() -> adapter("query:", "passage:").embed(CREDENTIAL, request))
        .isInstanceOf(ProviderException.class)
        .extracting(error -> ((ProviderException) error).code())
        .isEqualTo("MODEL_NOT_AVAILABLE");
    assertThat(received).isEmpty();
  }

  @Test
  void anEmptyBatchDoesNotTouchTheModel() {
    var reply =
        adapter("query:", "passage:")
            .embed(CREDENTIAL, new ProviderEmbeddingRequest(MODEL, List.of(),
                EmbeddingInputType.DOCUMENT));

    assertThat(reply.vectors()).isEmpty();
    assertThat(received).isEmpty();
  }

  @Test
  void wrapsInferenceFailuresAsProviderErrors() {
    var failing =
        new OnnxLocalProviderAdapter(
            new OnnxLocalSettings(MODEL, "query:", "passage:"),
            texts -> {
              throw new IllegalStateException("ort failure");
            });
    var request = new ProviderEmbeddingRequest(MODEL, List.of("x"), EmbeddingInputType.QUERY);

    assertThatThrownBy(() -> failing.embed(CREDENTIAL, request))
        .isInstanceOf(ProviderException.class)
        .hasCauseInstanceOf(IllegalStateException.class)
        .satisfies(error -> {
          var providerError = (ProviderException) error;
          assertThat(providerError.code()).isEqualTo("PROVIDER_INVOCATION_FAILED");
          // Saturación recuperable, no material inválido: la ingesta reintenta.
          assertThat(providerError.category())
              .isEqualTo(ProviderFailureCategory.PROVIDER_FAILURE);
        });
  }
}
