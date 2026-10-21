package ar.edu.utn.frc.tup.piv.llm.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureNormalizer;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.channels.UnresolvedAddressException;
import java.util.stream.Stream;
import javax.net.ssl.SSLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Compatibilidad del SPI y señales de transporte independientes de SDK. */
class ProviderFailureContractTest {
  @Test
  void legacyConstructorsPreserveCodeMessageCauseAndUnknownMetadata() {
    var cause = new RuntimeException("synthetic-private");
    var old = new ProviderException("FAKE_INTERRUPTED", "mensaje controlado");
    old.initCause(cause);
    var withCause = new ProviderException("UNSUPPORTED_OPERATION", "mensaje controlado", cause);
    for (var failure : new ProviderException[] {old, withCause}) {
      assertThat(failure.category()).isEqualTo(ProviderFailureCategory.UNKNOWN);
      assertThat(failure.metadata().httpStatus()).isNull();
      assertThat(failure.getMessage()).isEqualTo("mensaje controlado");
      assertThat(failure.getCause()).isSameAs(cause);
    }
    assertThat(old.code()).isEqualTo("FAKE_INTERRUPTED");
    assertThat(withCause.code()).isEqualTo("UNSUPPORTED_OPERATION");
  }

  @Test
  void metadataContainsOnlySafeCategoryStatusAndEconomicSignal() throws Exception {
    var metadata = ProviderFailure.http(429);
    var json = new ObjectMapper().valueToTree(metadata);
    assertThat(json.properties()).extracting(java.util.Map.Entry::getKey)
        .containsExactlyInAnyOrder("category", "httpStatus", "economicExhausted");
    assertThat(json.path("category").asText()).isEqualTo("CAPACITY_LIMITED");
    assertThat(json.path("httpStatus").asInt()).isEqualTo(429);
    assertThat(json.path("economicExhausted").asBoolean()).isFalse();
    var economic = new ObjectMapper().valueToTree(new ProviderFailure(ProviderFailureCategory.CAPACITY_LIMITED, 429, true));
    assertThat(economic.path("economicExhausted").asBoolean()).isTrue();
    assertThat(economic.size()).isEqualTo(json.size());
    assertThatThrownBy(() -> new ProviderFailure(null, null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new ProviderException("legacy", "safe", null, null))
        .isInstanceOf(NullPointerException.class);
  }

  @ParameterizedTest
  @MethodSource("transportFailures")
  void recognizesOnlyTypedTransportEvidence(Throwable cause, ProviderFailureCategory category) {
    var original = new RuntimeException("private", cause);
    var failure = ProviderFailureNormalizer.normalize("safe", original, ignored -> ProviderFailure.UNKNOWN);
    assertThat(failure.category()).isEqualTo(category);
    assertThat(failure.metadata().httpStatus()).isNull();
    assertThat(failure.getCause()).isSameAs(original);
  }

  static Stream<Arguments> transportFailures() {
    return Stream.of(
        Arguments.of(new SocketTimeoutException(), ProviderFailureCategory.TIMEOUT),
        Arguments.of(new NoRouteToHostException(), ProviderFailureCategory.TRANSPORT_FAILURE),
        Arguments.of(new UnknownHostException(), ProviderFailureCategory.TRANSPORT_FAILURE),
        Arguments.of(new SocketException(), ProviderFailureCategory.TRANSPORT_FAILURE),
        Arguments.of(new SSLException("synthetic"), ProviderFailureCategory.TRANSPORT_FAILURE),
        Arguments.of(new UnresolvedAddressException(), ProviderFailureCategory.TRANSPORT_FAILURE),
        Arguments.of(new InterruptedException(), ProviderFailureCategory.UNKNOWN));
  }

  @Test
  void causeCyclesTerminateWithoutGuessingOrLosingCause() {
    var first = new RuntimeException("429");
    var second = new RuntimeException("401");
    first.initCause(second);
    second.initCause(first);
    var failure = ProviderFailureNormalizer.normalize("safe", first, ignored -> ProviderFailure.UNKNOWN);
    assertThat(failure.category()).isEqualTo(ProviderFailureCategory.UNKNOWN);
    assertThat(failure.getCause()).isSameAs(first);
  }

  @Test
  void absentCauseRemainsUnknown() {
    var failure = ProviderFailureNormalizer.normalize("safe", null, ignored -> ProviderFailure.UNKNOWN);
    assertThat(failure.category()).isEqualTo(ProviderFailureCategory.UNKNOWN);
    assertThat(failure.getCause()).isNull();
  }

  @Test
  void preservesUnexpectedHttpStatusWithoutInventingErrorMeaning() {
    assertThat(ProviderFailure.http(302)).isEqualTo(new ProviderFailure(ProviderFailureCategory.UNKNOWN, 302));
    assertThat(ProviderFailure.http(600).category()).isEqualTo(ProviderFailureCategory.UNKNOWN);
    assertThat(ProviderFailure.http(422).category()).isEqualTo(ProviderFailureCategory.INVALID_REQUEST);
  }
}
