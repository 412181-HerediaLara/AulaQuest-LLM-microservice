package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.EmbeddingInputType;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.model.googleai.GoogleAiEmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.model.output.TokenUsage;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Verifica la frontera de embeddings contra un modelo SDK simulado (Vía B,
 * ADR-023): dimensión 768 y `taskType` según el rol del texto. */
class GeminiProviderAdapterEmbeddingTest {
  /** Texto sintético que solo puede vivir en la causa interna del error. */
  private static final String PRIVATE_MARKER = "synthetic-body-prompt-key-429-marker";

  /** Modelo de embeddings de prueba. */
  private static final String MODEL_ID = "gemini-embedding-001";

  @Test
  void documentEmbeddingRequests768DimensionsAndDocumentTaskType() {
    try (var sdk = mockStatic(GoogleAiEmbeddingModel.class)) {
      var builder = mock(GoogleAiEmbeddingModel.GoogleAiEmbeddingModelBuilder.class, RETURNS_SELF);
      var model = mock(GoogleAiEmbeddingModel.class);
      sdk.when(GoogleAiEmbeddingModel::builder).thenReturn(builder);
      when(builder.build()).thenReturn(model);
      when(model.embedAll(anyList()))
          .thenReturn(Response.from(List.of(Embedding.from(new float[768])), new TokenUsage(42)));
      var adapter = new GeminiProviderAdapter(new ObjectMapper());

      ProviderEmbeddings result =
          adapter.embed(
              credential(),
              new ProviderEmbeddingRequest(MODEL_ID, List.of("chunk"), EmbeddingInputType.DOCUMENT));

      assertThat(result.vectors()).hasSize(1);
      assertThat(result.vectors().get(0)).hasSize(768);
      assertThat(result.inputTokens()).isEqualTo(42);
      verify(builder).outputDimensionality(768);
      verify(builder).taskType(GoogleAiEmbeddingModel.TaskType.RETRIEVAL_DOCUMENT);
    }
  }

  @Test
  void queryEmbeddingRequestsQueryTaskType() {
    try (var sdk = mockStatic(GoogleAiEmbeddingModel.class)) {
      var builder = mock(GoogleAiEmbeddingModel.GoogleAiEmbeddingModelBuilder.class, RETURNS_SELF);
      var model = mock(GoogleAiEmbeddingModel.class);
      sdk.when(GoogleAiEmbeddingModel::builder).thenReturn(builder);
      when(builder.build()).thenReturn(model);
      when(model.embedAll(anyList()))
          .thenReturn(Response.from(List.of(Embedding.from(new float[768])), null));
      var adapter = new GeminiProviderAdapter(new ObjectMapper());

      ProviderEmbeddings result =
          adapter.embed(
              credential(),
              new ProviderEmbeddingRequest(MODEL_ID, List.of("pregunta"), EmbeddingInputType.QUERY));

      assertThat(result.vectors()).hasSize(1);
      assertThat(result.inputTokens()).isZero();
      verify(builder).taskType(GoogleAiEmbeddingModel.TaskType.RETRIEVAL_QUERY);
    }
  }

  @Test
  void emptyTextsProduceNoVectorsAndDoNotCallTheProvider() {
    try (var sdk = mockStatic(GoogleAiEmbeddingModel.class)) {
      var adapter = new GeminiProviderAdapter(new ObjectMapper());

      ProviderEmbeddings result =
          adapter.embed(
              credential(),
              new ProviderEmbeddingRequest(MODEL_ID, List.of(), EmbeddingInputType.DOCUMENT));

      assertThat(result.vectors()).isEmpty();
      assertThat(result.inputTokens()).isZero();
      sdk.verifyNoInteractions();
    }
  }

  @Test
  void missingApiKeyIsInvalidCredential() {
    var adapter = new GeminiProviderAdapter(new ObjectMapper());

    var failure =
        catchThrowableOfType(
            () ->
                adapter.embed(
                    new ProviderCredentialMaterial("gemini", Map.of(), Map.of()),
                    new ProviderEmbeddingRequest(MODEL_ID, List.of("x"), EmbeddingInputType.DOCUMENT)),
            ProviderException.class);

    assertThat(failure.code()).isEqualTo("INVALID_CREDENTIAL");
    assertThat(failure.category()).isEqualTo(ProviderFailureCategory.INVALID_CONFIGURATION);
  }

  @Test
  void providerFailureIsNormalizedWithoutLeakingText() {
    try (var sdk = mockStatic(GoogleAiEmbeddingModel.class)) {
      var builder = mock(GoogleAiEmbeddingModel.GoogleAiEmbeddingModelBuilder.class, RETURNS_SELF);
      var model = mock(GoogleAiEmbeddingModel.class);
      sdk.when(GoogleAiEmbeddingModel::builder).thenReturn(builder);
      when(builder.build()).thenReturn(model);
      when(model.embedAll(anyList())).thenThrow(new RateLimitException(PRIVATE_MARKER));
      var adapter = new GeminiProviderAdapter(new ObjectMapper());

      var failure =
          catchThrowableOfType(
              () ->
                  adapter.embed(
                      credential(),
                      new ProviderEmbeddingRequest(MODEL_ID, List.of("chunk"), EmbeddingInputType.QUERY)),
              ProviderException.class);

      assertThat(failure.code()).isEqualTo("PROVIDER_INVOCATION_FAILED");
      assertThat(failure.category()).isEqualTo(ProviderFailureCategory.CAPACITY_LIMITED);
      assertThat(failure.getMessage()).doesNotContain(PRIVATE_MARKER);
    }
  }

  private ProviderCredentialMaterial credential() {
    return new ProviderCredentialMaterial("gemini", Map.of(), Map.of("apiKey", "synthetic-test-key"));
  }
}
