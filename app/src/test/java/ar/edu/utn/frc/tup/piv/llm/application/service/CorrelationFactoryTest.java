package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CorrelationFactoryTest {

  /** Traza W3C válida y fija usada para verificar la preservación. */
  private static final String VALID_TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  /** Patrón de un {@code traceparent} W3C válido. */
  private static final String TRACEPARENT_PATTERN = "00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}";

  private final CorrelationFactory factory = new CorrelationFactory();
  private final UUID eventId = UUID.randomUUID();

  @Test
  void preservesAValidRequestIdAndTraceparent() {
    CorrelationFactory.Correlation resolved =
        factory.resolve("req-1", VALID_TRACEPARENT, eventId);

    assertThat(resolved.requestId()).isEqualTo("req-1");
    assertThat(resolved.traceparent()).isEqualTo(VALID_TRACEPARENT);
  }

  @Test
  void derivesTheRequestIdFromTheEventWhenMissingOrInvalid() {
    assertThat(factory.resolve(null, VALID_TRACEPARENT, eventId).requestId())
        .isEqualTo(eventId.toString());
    assertThat(factory.resolve("   ", VALID_TRACEPARENT, eventId).requestId())
        .isEqualTo(eventId.toString());
    assertThat(factory.resolve("x".repeat(129), VALID_TRACEPARENT, eventId).requestId())
        .isEqualTo(eventId.toString());
  }

  @Test
  void derivesAValidW3cTraceparentWhenMissingOrInvalid() {
    assertThat(factory.resolve("req-1", null, eventId).traceparent())
        .isEqualTo(CorrelationFactory.deriveTraceparent(eventId));
    assertThat(factory.resolve("req-1", "   ", eventId).traceparent())
        .isEqualTo(CorrelationFactory.deriveTraceparent(eventId));
    assertThat(factory.resolve("req-1", "traza-no-w3c", eventId).traceparent())
        .isEqualTo(CorrelationFactory.deriveTraceparent(eventId));
    assertThat(factory.resolve("req-1", "00-" + "0".repeat(32) + "-" + "1".repeat(16) + "-01",
        eventId).traceparent()).isEqualTo(CorrelationFactory.deriveTraceparent(eventId));
    assertThat(factory.resolve("req-1", "00-" + "1".repeat(32) + "-" + "0".repeat(16) + "-01",
        eventId).traceparent()).isEqualTo(CorrelationFactory.deriveTraceparent(eventId));
  }

  @Test
  void derivedTraceparentIsAValidW3cContextWithTheDocumentedSeed() {
    String traceparent = factory.resolve(null, null, eventId).traceparent();
    String expectedTraceId =
        UUID.nameUUIDFromBytes(
                ("llm.kafka.trace.v1/" + eventId).getBytes(StandardCharsets.UTF_8))
            .toString()
            .replace("-", "");

    assertThat(traceparent).matches(TRACEPARENT_PATTERN);
    assertThat(traceparent.substring(3, 35)).isEqualTo(expectedTraceId);
    assertThat(traceparent.substring(3, 35)).isNotEqualTo("0".repeat(32));
    assertThat(traceparent.substring(36, 52)).isNotEqualTo("0".repeat(16));
  }

  @Test
  void isDeterministicForTheSameEventIdAndDistinctAcrossEvents() {
    CorrelationFactory.Correlation first = factory.resolve(null, null, eventId);
    CorrelationFactory.Correlation second = factory.resolve(null, "invalid", eventId);
    CorrelationFactory.Correlation other = factory.resolve(null, null, UUID.randomUUID());

    assertThat(first).isEqualTo(second);
    assertThat(first.requestId()).isEqualTo(second.requestId());
    assertThat(first.traceparent()).isEqualTo(second.traceparent());
    assertThat(other.traceparent()).isNotEqualTo(first.traceparent());
  }

  @Test
  void requestIdValidationRejectsBlankAndOverlongValues() {
    assertThat(CorrelationFactory.isValidRequestId("req-1")).isTrue();
    assertThat(CorrelationFactory.isValidRequestId(null)).isFalse();
    assertThat(CorrelationFactory.isValidRequestId("  ")).isFalse();
    assertThat(CorrelationFactory.isValidRequestId("x".repeat(129))).isFalse();
  }

  @Test
  void traceparentValidationRejectsMalformedAndZeroIdentifiers() {
    assertThat(factory.isValidTraceparent(VALID_TRACEPARENT)).isTrue();
    assertThat(factory.isValidTraceparent(null)).isFalse();
    assertThat(factory.isValidTraceparent("")).isFalse();
    assertThat(factory.isValidTraceparent("00-abc-def-01")).isFalse();
    assertThat(factory.isValidTraceparent("01-" + "1".repeat(32) + "-" + "1".repeat(16) + "-01"))
        .isFalse();
    assertThat(factory.isValidTraceparent("00-" + "0".repeat(32) + "-" + "1".repeat(16) + "-01"))
        .isFalse();
    assertThat(factory.isValidTraceparent("00-" + "1".repeat(32) + "-" + "0".repeat(16) + "-01"))
        .isFalse();
  }
}
