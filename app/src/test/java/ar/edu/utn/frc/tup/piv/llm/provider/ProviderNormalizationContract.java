package ar.edu.utn.frc.tup.piv.llm.provider;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.exception.UnresolvedModelServerException;
import dev.langchain4j.internal.ExceptionMapper;
import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Escenarios compartidos ejecutados contra invoke() de cada adapter real. */
public abstract class ProviderNormalizationContract {
  /** Marca sintética que solo puede existir en la causa interna. */
  protected static final String PRIVATE_MARKER = "synthetic-body-prompt-key-429-401-marker";

  /** @param cause fallo entregado por el modelo SDK simulado
   * @return fallo normalizado por invoke() */
  protected abstract ProviderException invokeFailure(RuntimeException cause);

  /** @return rechazo real de una credencial local incompleta */
  protected abstract ProviderException invalidConfiguration();

  @ParameterizedTest
  @MethodSource("httpFailures")
  void mapsStructuredHttpStatusAndPreservesOriginalCause(int status, ProviderFailureCategory category) {
    var sdk = ExceptionMapper.DEFAULT.mapException(new HttpException(status, PRIVATE_MARKER));
    var original = new RuntimeException("outer", sdk);
    ProviderException normalized = invokeFailure(original);
    assertSafeFailure(normalized, original, category);
    assertThat(normalized.metadata().httpStatus()).isEqualTo(status);
  }

  static Stream<Arguments> httpFailures() {
    return Stream.of(
        Arguments.of(400, ProviderFailureCategory.INVALID_REQUEST),
        Arguments.of(401, ProviderFailureCategory.ACCESS_DENIED),
        Arguments.of(403, ProviderFailureCategory.ACCESS_DENIED),
        Arguments.of(404, ProviderFailureCategory.RESOURCE_NOT_FOUND),
        Arguments.of(408, ProviderFailureCategory.TIMEOUT),
        Arguments.of(429, ProviderFailureCategory.CAPACITY_LIMITED),
        Arguments.of(500, ProviderFailureCategory.PROVIDER_FAILURE),
        Arguments.of(503, ProviderFailureCategory.PROVIDER_FAILURE));
  }

  @ParameterizedTest
  @MethodSource("typedFailures")
  void recognizesTypedSignalsWithoutInventingHttpStatus(RuntimeException cause, ProviderFailureCategory category) {
    ProviderException normalized = invokeFailure(cause);
    assertSafeFailure(normalized, cause, category);
    assertThat(normalized.metadata().httpStatus()).isNull();
  }

  static Stream<Arguments> typedFailures() {
    return Stream.of(
        Arguments.of(new InvalidRequestException(PRIVATE_MARKER), ProviderFailureCategory.INVALID_REQUEST),
        Arguments.of(new AuthenticationException(PRIVATE_MARKER), ProviderFailureCategory.ACCESS_DENIED),
        Arguments.of(new ModelNotFoundException(PRIVATE_MARKER), ProviderFailureCategory.RESOURCE_NOT_FOUND),
        Arguments.of(new RateLimitException(PRIVATE_MARKER), ProviderFailureCategory.CAPACITY_LIMITED),
        Arguments.of(new TimeoutException(PRIVATE_MARKER), ProviderFailureCategory.TIMEOUT),
        Arguments.of(new InternalServerException(PRIVATE_MARKER), ProviderFailureCategory.PROVIDER_FAILURE),
        Arguments.of(new UnresolvedModelServerException(PRIVATE_MARKER), ProviderFailureCategory.TRANSPORT_FAILURE),
        Arguments.of(new RuntimeException(new HttpTimeoutException(PRIVATE_MARKER)), ProviderFailureCategory.TIMEOUT));
  }

  @Test
  void findsConnectionSignalInIntermediateCause() throws Exception {
    var connection = new ConnectException(PRIVATE_MARKER);
    connection.initCause(new ClosedChannelException());
    var original = new RuntimeException(PRIVATE_MARKER, connection);
    ProviderException normalized = invokeFailure(original);
    assertSafeFailure(normalized, original, ProviderFailureCategory.TRANSPORT_FAILURE);
    assertThat(normalized.metadata().httpStatus()).isNull();
  }

  @Test
  void doesNotClassifyByMessagesOrGenericIoExceptions() {
    var original = new IllegalArgumentException(PRIVATE_MARKER, new IOException(PRIVATE_MARKER));
    ProviderException normalized = invokeFailure(original);
    assertSafeFailure(normalized, original, ProviderFailureCategory.UNKNOWN);
    assertThat(normalized.metadata().httpStatus()).isNull();
  }

  @Test
  void missingLocalCredentialIsConfigurationAndPreservesLegacyCode() {
    ProviderException normalized = invalidConfiguration();
    assertThat(normalized.code()).isEqualTo("INVALID_CREDENTIAL");
    assertThat(normalized.category()).isEqualTo(ProviderFailureCategory.INVALID_CONFIGURATION);
    assertThat(normalized.metadata().httpStatus()).isNull();
    assertThat(normalized.getCause()).isNull();
  }

  private void assertSafeFailure(ProviderException normalized, Throwable cause, ProviderFailureCategory category) {
    assertThat(normalized.code()).isEqualTo("PROVIDER_INVOCATION_FAILED");
    assertThat(normalized.category()).isEqualTo(category);
    assertThat(normalized.getCause()).isSameAs(cause);
    assertThat(normalized.getMessage()).doesNotContain(PRIVATE_MARKER);
    assertThat(normalized.metadata().toString()).doesNotContain(PRIVATE_MARKER);
  }
}
