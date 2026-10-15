package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class NotificationPortTest {

  private static final String VALID =
      "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

  @Test
  void acceptsAWellFormedCorrelation() {
    assertThat(new NotificationPort.Correlation("req-1", VALID).traceparent()).isEqualTo(VALID);
  }

  @Test
  void rejectsAnInvalidRequestId() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new NotificationPort.Correlation(null, VALID));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new NotificationPort.Correlation("   ", VALID));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new NotificationPort.Correlation("x".repeat(129), VALID));
  }

  @Test
  void rejectsAnInvalidTraceparent() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new NotificationPort.Correlation("req-1", null));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new NotificationPort.Correlation("req-1", "not-a-traceparent"));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new NotificationPort.Correlation(
                    "req-1", "00-00000000000000000000000000000000-b7ad6b7169203331-01"));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new NotificationPort.Correlation(
                    "req-1", "00-0af7651916cd43dd8448eb211c80319c-0000000000000000-01"));
  }
}
