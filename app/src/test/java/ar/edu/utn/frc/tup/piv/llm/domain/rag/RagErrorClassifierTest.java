package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingConfigurationException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.net.SocketTimeoutException;
import org.junit.jupiter.api.Test;

class RagErrorClassifierTest {
  private final RagErrorClassifier classifier = new RagErrorClassifier();

  @Test
  void missingTranscriptIsPermanent() {
    assertThat(classifier.isTransient(new TranscriptNotFoundException("http://v"))).isFalse();
  }

  @Test
  void aBlockedTranscriptIsTransient() {
    // El proveedor limitó o bloqueó la petición (cuerpo vacío, 429): se reintenta.
    assertThat(classifier.isTransient(new TranscriptBlockedException("track vacío"))).isTrue();
  }

  @Test
  void httpClientErrorsArePermanent() {
    assertThat(classifier.isTransient(new HtmlExtractionException("http://x", 404))).isFalse();
    assertThat(classifier.isTransient(new HtmlExtractionException("http://x", 403))).isFalse();
  }

  @Test
  void aMissingObjectIsTransientButADeniedOneIsNot() {
    // #7607: el 404 del almacenamiento se reintenta; 400/403 son permanentes.
    assertThat(classifier.isTransient(new ObjectDownloadException("x", 404))).isTrue();
    assertThat(classifier.isTransient(new ObjectDownloadException("x", 403))).isFalse();
    assertThat(classifier.isTransient(new ObjectDownloadException("x", 400))).isFalse();
    assertThat(classifier.isTransient(new ObjectDownloadException("x", 503))).isTrue();
  }

  @Test
  void httpServerAndNetworkErrorsAreTransient() {
    assertThat(classifier.isTransient(new HtmlExtractionException("http://x", 500))).isTrue();
    assertThat(classifier.isTransient(new HtmlExtractionException("http://x", 0))).isTrue();
  }

  @Test
  void courseContentErrorsFollowTheHttpStatus() {
    assertThat(classifier.isTransient(new CourseContentException("/d", 404, "no existe"))).isFalse();
    assertThat(classifier.isTransient(new CourseContentException("/d", 413, "muy grande"))).isFalse();
    assertThat(classifier.isTransient(new CourseContentException("/d", 503, "caido"))).isTrue();
    assertThat(classifier.isTransient(new CourseContentException("/d", 0, "timeout"))).isTrue();
  }

  @Test
  void invalidDocumentSourceIsPermanent() {
    assertThat(classifier.isTransient(new InvalidDocumentSourceException("cifrado"))).isFalse();
  }

  @Test
  void socketTimeoutIsTransient() {
    assertThat(classifier.isTransient(new SocketTimeoutException("timeout"))).isTrue();
  }

  @Test
  void walksTheCauseChain() {
    RuntimeException wrapped =
        new RuntimeException("outer", new HtmlExtractionException("http://x", 404));
    assertThat(classifier.isTransient(wrapped)).isFalse();
  }

  @Test
  void ocrTimeoutIsTransient() {
    assertThat(classifier.isTransient(new OcrTimeoutException("OCR lento"))).isTrue();
  }

  @Test
  void embeddingTimeoutIsTransient() {
    assertThat(classifier.isTransient(new EmbeddingTimeoutException("el proveedor no responde")))
        .isTrue();
  }

  @Test
  void anEmbeddingConfigurationFailureIsPermanent() {
    assertThat(
            classifier.isTransient(
                new EmbeddingConfigurationException("La función embedding está deshabilitada")))
        .isFalse();
  }

  @Test
  void anInvalidEmbeddingVectorIsPermanent() {
    assertThat(classifier.isTransient(new InvalidEmbeddingException("384 dimensiones")))
        .isFalse();
  }

  @Test
  void providerUnavailableAndModelTimeoutAreTransient() {
    // Son las que lanza el AI Gateway cuando el proveedor se cayó o no respondió a
    // tiempo: ProviderException es final y no las envuelve, así que sin tipificarlas
    // iban al default y el material terminaba en DLQ en el primer intento.
    assertThat(classifier.isTransient(new ProviderUnavailableException("HTTP 503"))).isTrue();
    assertThat(classifier.isTransient(new ModelTimeoutException("se agotó el plazo"))).isTrue();
  }

  @Test
  void aModelUnavailableFailureKeepsTheClassificationOfTheIllegalStateItReplaces() {
    // Un despliegue o una credencial que desapareció no se arregla reintentando,
    // igual que antes de tiparlo; y si trae la causa del proveedor, manda esa.
    assertThat(classifier.isTransient(new ModelUnavailableException("sin credencial activa")))
        .isFalse();
    assertThat(
            classifier.isTransient(
                new ModelUnavailableException("fallo", new SocketTimeoutException("lento"))))
        .isTrue();
  }

  @Test
  void anInProcessEngineFailureIsSaturationAndThereforeTransient() {
    // El adaptador ONNX local tipifica el fallo del motor como PROVIDER_FAILURE:
    // una caída en proceso es saturación recuperable, no un material inválido.
    var engineFailure =
        new ProviderException(
            "PROVIDER_INVOCATION_FAILED",
            "El modelo ONNX local no pudo vectorizar",
            new IllegalStateException("ort"),
            ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));

    assertThat(classifier.isTransient(engineFailure)).isTrue();
  }

  @Test
  void anExhaustedBudgetIsPermanentBecauseItOnlyResetsTheNextDay() {
    // El presupuesto de GatewayBudget es diario: los cuatro intentos caben en
    // minutos, así que reintentar no puede cambiar el resultado.
    assertThat(
            classifier.isTransient(
                new BudgetExceededException(ModelFunction.EMBEDDING, "presupuesto agotado")))
        .isFalse();
  }

  @Test
  void unknownFailuresArePermanent() {
    assertThat(classifier.isTransient(new IllegalStateException("raro"))).isFalse();
  }

  @Test
  void walksTheCauseChainToAnUntypedFailure() {
    RuntimeException wrapped = new RuntimeException("outer", new IllegalStateException("raro"));

    assertThat(classifier.isTransient(wrapped)).isFalse();
  }

  @Test
  void walksTheCauseChainToAnEmbeddingTimeout() {
    RuntimeException wrapped = new RuntimeException("outer", new EmbeddingTimeoutException("tarde"));

    assertThat(classifier.isTransient(wrapped)).isTrue();
  }

  @Test
  void providerTimeoutNetworkAndSaturationAreTransient() {
    assertThat(classifier.isTransient(providerFailure(ProviderFailureCategory.TIMEOUT))).isTrue();
    assertThat(classifier.isTransient(providerFailure(ProviderFailureCategory.TRANSPORT_FAILURE)))
        .isTrue();
    assertThat(classifier.isTransient(providerFailure(ProviderFailureCategory.PROVIDER_FAILURE)))
        .isTrue();
    assertThat(classifier.isTransient(providerFailure(ProviderFailureCategory.CAPACITY_LIMITED)))
        .isTrue();
  }

  @Test
  void providerRejectionsAndConfigurationArePermanent() {
    assertThat(classifier.isTransient(providerFailure(ProviderFailureCategory.ACCESS_DENIED)))
        .isFalse();
    assertThat(classifier.isTransient(providerFailure(ProviderFailureCategory.INVALID_CONFIGURATION)))
        .isFalse();
    assertThat(classifier.isTransient(providerFailure(ProviderFailureCategory.RESOURCE_NOT_FOUND)))
        .isFalse();
    assertThat(classifier.isTransient(providerFailure(ProviderFailureCategory.INVALID_REQUEST)))
        .isFalse();
    assertThat(classifier.isTransient(providerFailure(ProviderFailureCategory.UNKNOWN))).isFalse();
  }

  @Test
  void legacyProviderCodeWithoutMetadataIsPermanent() {
    assertThat(classifier.isTransient(new ProviderException("PROVIDER_ERROR", "fallo"))).isFalse();
  }

  @Test
  void providerHttpStatusesFollowTheirCategory() {
    assertThat(classifier.isTransient(providerHttpFailure(429))).isTrue();
    assertThat(classifier.isTransient(providerHttpFailure(503))).isTrue();
    assertThat(classifier.isTransient(providerHttpFailure(408))).isTrue();
    assertThat(classifier.isTransient(providerHttpFailure(403))).isFalse();
    assertThat(classifier.isTransient(providerHttpFailure(404))).isFalse();
    assertThat(classifier.isTransient(providerHttpFailure(400))).isFalse();
  }

  @Test
  void unwrapsTheGatewayWrapperToReachTheSaturatedProvider() {
    // Cuando el Gateway agota sus propios intentos envuelve el fallo en un
    // RuntimeException que conserva la causa; el clasificador debe bajar hasta el
    // ProviderException para ver la categoria.
    RuntimeException wrapped =
        new IllegalStateException(
            "Fallo al invocar el adaptador de embeddings",
            providerFailure(ProviderFailureCategory.CAPACITY_LIMITED));

    assertThat(classifier.isTransient(wrapped)).isTrue();
  }

  @Test
  void aRepositoryRateLimitIsTransientButAnInvalidOneIsPermanent() {
    assertThat(classifier.isTransient(new RepositoryExtractionException("o/r", 429))).isTrue();
    assertThat(classifier.isTransient(new RepositoryExtractionException("o/r", 503))).isTrue();
    assertThat(classifier.isTransient(new RepositoryExtractionException("o/r", 0))).isTrue();
    assertThat(classifier.isTransient(new RepositoryExtractionException("o/r", 404))).isFalse();
    assertThat(classifier.isTransient(new RepositoryExtractionException("o/r", 403))).isFalse();
    assertThat(classifier.isTransient(new RepositoryExtractionException("o/r", 422))).isFalse();
  }

  private static ProviderException providerFailure(ProviderFailureCategory category) {
    return new ProviderException(
        "PROVIDER_ERROR", "fallo del proveedor", null, ProviderFailure.of(category));
  }

  private static ProviderException providerHttpFailure(int httpStatus) {
    return new ProviderException(
        "PROVIDER_HTTP_ERROR", "fallo del proveedor", null, ProviderFailure.http(httpStatus));
  }
}
