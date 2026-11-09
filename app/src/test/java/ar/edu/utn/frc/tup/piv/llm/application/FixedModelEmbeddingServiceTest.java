package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.FixedModelEmbeddingService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Vectoriza con un modelo fijo, sin asignación de ninguna organización. */
class FixedModelEmbeddingServiceTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(1);

  private EmbeddingPort adapter;
  private FixedModelEmbeddingService service;

  @BeforeEach
  void setUp() {
    adapter = mock(EmbeddingPort.class);
    service = new FixedModelEmbeddingService(adapter, "onnx-local", "m");
  }

  private static EmbeddingResult result(float[] vector) {
    return new EmbeddingResult(vector, "onnx-local", "m");
  }

  @Test
  void aQuestionIsEmbeddedWithTheGivenProviderAndModel() {
    when(adapter.embedQuery(any(), any())).thenReturn(result(new float[768]));

    assertThat(service.embedQuery("hola", TIMEOUT).vector()).hasSize(768);

    var deployment = ArgumentCaptor.forClass(ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary.class);
    verify(adapter).embedQuery(deployment.capture(), any());
    assertThat(deployment.getValue().provider()).isEqualTo("onnx-local");
    assertThat(deployment.getValue().modelId()).isEqualTo("m");
  }

  @Test
  void aBatchIsEmbeddedAndAnEmptyOneNeverCallsTheAdapter() {
    when(adapter.embedDocuments(any(), any())).thenReturn(List.of(result(new float[768])));

    assertThat(service.embedBatch(List.of("a"), TIMEOUT)).hasSize(1);
    assertThat(service.embedBatch(List.of(), TIMEOUT)).isEmpty();
    assertThat(service.embedBatch(null, TIMEOUT)).isEmpty();
  }

  @Test
  void aBatchRejectsMissingEmptyWrongDimensionAndNonFiniteVectors() {
    when(adapter.embedDocuments(any(), any())).thenReturn(Arrays.asList(result(new float[0]), null));
    assertThatThrownBy(() -> service.embedBatch(List.of("a", "b"), TIMEOUT))
        .isInstanceOf(InvalidEmbeddingException.class);

    when(adapter.embedDocuments(any(), any())).thenReturn(Arrays.asList((EmbeddingResult) null));
    assertThatThrownBy(() -> service.embedBatch(List.of("a"), TIMEOUT))
        .isInstanceOf(InvalidEmbeddingException.class);

    when(adapter.embedDocuments(any(), any())).thenReturn(List.of(result(new float[3])));
    assertThatThrownBy(() -> service.embedBatch(List.of("a"), TIMEOUT))
        .isInstanceOf(InvalidEmbeddingException.class);

    float[] nan = new float[768];
    nan[0] = Float.NaN;
    when(adapter.embedDocuments(any(), any())).thenReturn(List.of(result(nan)));
    assertThatThrownBy(() -> service.embedBatch(List.of("a"), TIMEOUT))
        .isInstanceOf(InvalidEmbeddingException.class);

    when(adapter.embedDocuments(any(), any())).thenReturn(null);
    assertThatThrownBy(() -> service.embedBatch(List.of("a"), TIMEOUT))
        .isInstanceOf(InvalidEmbeddingException.class);
  }

  @Test
  void aNullOrWrongQuestionVectorIsRejected() {
    when(adapter.embedQuery(any(), any())).thenReturn(result(null));
    assertThatThrownBy(() -> service.embedQuery("hola", TIMEOUT))
        .isInstanceOf(InvalidEmbeddingException.class);

    when(adapter.embedQuery(any(), any())).thenReturn(result(new float[2]));
    assertThatThrownBy(() -> service.embedQuery("hola", TIMEOUT))
        .isInstanceOf(InvalidEmbeddingException.class);
  }
}
