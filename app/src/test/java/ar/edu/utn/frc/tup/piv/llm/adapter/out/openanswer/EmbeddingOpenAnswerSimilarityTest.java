package ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiCorrectionUnavailableException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class EmbeddingOpenAnswerSimilarityTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(3);

  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private final EmbeddingOpenAnswerSimilarity similarity =
      new EmbeddingOpenAnswerSimilarity(embeddings, TIMEOUT);

  @Test
  void returnsTheCosineWithTheClosestFragment() {
    when(embeddings.embed("respuesta", TIMEOUT)).thenReturn(vector(1, 0));
    when(embeddings.embedBatch(List.of("lejos", "cerca"), TIMEOUT))
        .thenReturn(List.of(vector(0, 1), vector(1, 0.1f)));

    double measured = similarity.similarity("respuesta", List.of("lejos", "cerca"));

    assertThat(measured).isCloseTo(0.995, within(0.001));
  }

  @Test
  void skipsFragmentsThatCouldNotBeVectorized() {
    when(embeddings.embed("respuesta", TIMEOUT)).thenReturn(vector(1, 0));
    when(embeddings.embedBatch(any(), any()))
        .thenReturn(Arrays.asList(null, new EmbeddingResult(new float[0], "onnx", "e5"),
            vector(1, 0)));

    assertThat(similarity.similarity("respuesta", List.of("a", "b", "c")))
        .isCloseTo(1.0, within(1e-6));
  }

  @Test
  void withoutAnyVectorizedFragmentTheAiIsUnavailable() {
    when(embeddings.embed("respuesta", TIMEOUT)).thenReturn(vector(1, 0));
    when(embeddings.embedBatch(any(), any())).thenReturn(Arrays.asList((EmbeddingResult) null));

    assertThatThrownBy(() -> similarity.similarity("respuesta", List.of("a")))
        .isInstanceOf(AiCorrectionUnavailableException.class);
  }

  @Test
  void aGatewayFailureMeansTheAiIsUnavailable() {
    when(embeddings.embed(anyString(), any()))
        .thenThrow(new EmbeddingTimeoutException("timeout"));

    assertThatThrownBy(() -> similarity.similarity("respuesta", List.of("a")))
        .isInstanceOf(AiCorrectionUnavailableException.class)
        .hasMessageContaining("EmbeddingTimeoutException");
  }

  private static EmbeddingResult vector(float... values) {
    return new EmbeddingResult(values, "onnx", "e5");
  }
}
