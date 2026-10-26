package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ParameterSourcePort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class Par14ThresholdsRemoteTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final ParameterSourcePort source = mock(ParameterSourcePort.class);
  private final MovableClock clock = new MovableClock();
  private final Par14Thresholds par14 = new Par14Thresholds(source, clock);

  private JsonNode json(String text) throws Exception {
    return mapper.readTree(text);
  }

  @Test
  void theFirstUseReadsBackofficeAndLaterUsesWithinTenMinutesReuseIt() throws Exception {
    when(source.read("PAR-14")).thenReturn(Optional.of(json("{\"average\":3,\"dimension\":7}")));

    assertThat(par14.current()).isEqualTo(new Thresholds(new BigDecimal("3"), 7));
    clock.advance(Duration.ofMinutes(9));
    par14.current();

    verify(source, times(1)).read("PAR-14");
  }

  @Test
  void afterTenMinutesItReadsAgainAndTakesTheNewValue() throws Exception {
    when(source.read("PAR-14")).thenReturn(Optional.of(json("{\"average\":3,\"dimension\":7}")));
    par14.current();
    when(source.read("PAR-14")).thenReturn(Optional.of(json("{\"average\":4,\"dimension\":8}")));
    clock.advance(Duration.ofMinutes(10));

    assertThat(par14.current().dimension()).isEqualTo(8);
    verify(source, times(2)).read("PAR-14");
  }

  @Test
  void whenBackofficeFailsTheUsualOnesApplyAndItRetriesAfterAMinute() throws Exception {
    when(source.read("PAR-14")).thenThrow(new IllegalStateException("caído"));

    assertThat(par14.forRun()).isEqualTo(Thresholds.DEFAULT);
    par14.current();
    verify(source, times(1)).read("PAR-14");

    doReturn(Optional.of(json("{\"average\":2,\"dimension\":6}"))).when(source).read("PAR-14");
    clock.advance(Duration.ofMinutes(1));

    assertThat(par14.current().dimension()).isEqualTo(6);
  }

  @Test
  void anAbsentOrInvalidValueKeepsTheUsualOnesAndRetriesLater() throws Exception {
    when(source.read("PAR-14")).thenReturn(Optional.empty());
    assertThat(par14.current()).isEqualTo(Thresholds.DEFAULT);

    when(source.read("PAR-14")).thenReturn(Optional.of(json("{\"promedio\":3}")));
    clock.advance(Duration.ofMinutes(1));
    assertThat(par14.current()).isEqualTo(Thresholds.DEFAULT);
    verify(source, times(2)).read("PAR-14");
  }

  @Test
  void anEventAppliesAtOnceAndCountsAsFreshSoItDoesNotRead() throws Exception {
    par14.update(json("{\"average\":1,\"dimension\":2}"), 1_000L);

    assertThat(par14.current().dimension()).isEqualTo(2);
    verify(source, times(0)).read("PAR-14");
  }

  @Test
  void aReadingKeepsTheEventOrderSoAReplayedOldEventCannotOverwriteIt() throws Exception {
    par14.update(json("{\"average\":1,\"dimension\":2}"), 2_000L);
    when(source.read("PAR-14")).thenReturn(Optional.of(json("{\"average\":5,\"dimension\":9}")));
    clock.advance(Duration.ofMinutes(10));
    assertThat(par14.current().dimension()).isEqualTo(9);

    assertThat(par14.update(json("{\"average\":1,\"dimension\":3}"), 1_000L)).isFalse();
    assertThat(par14.current().dimension()).isEqualTo(9);
  }

  @Test
  void anEventThatArrivesDuringTheReadingIsNotOverwrittenByIt() throws Exception {
    when(source.read("PAR-14")).thenAnswer(call -> {
      par14.update(json("{\"average\":3,\"dimension\":7}"), 5_000L);
      return Optional.of(json("{\"average\":5,\"dimension\":10}"));
    });

    par14.current();

    assertThat(par14.current()).isEqualTo(new Thresholds(new BigDecimal("3"), 7));
  }

  /** Reloj que se mueve a mano. */
  private static final class MovableClock extends Clock {
    private Instant now = Instant.parse("2026-10-25T10:00:00Z");

    void advance(Duration amount) {
      now = now.plus(amount);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
