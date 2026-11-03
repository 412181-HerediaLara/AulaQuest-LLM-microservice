package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CreditDrawdownTest {
  private record Segment(String id, String lot, BigDecimal remaining) { }

  @Test
  void takesInDurableOrderAndReturnsWhatNoSegmentCovers() {
    var segments = List.of(new Segment("a", "x", money("3")), new Segment("b", "y", money("2")));
    List<String> draws = new ArrayList<>();
    BigDecimal remainder = CreditDrawdown.drain(segments, money("7"), Segment::remaining,
        (segment, amount) -> draws.add(segment.id() + "=" + amount.toPlainString()));
    assertThat(draws).containsExactly("a=3", "b=2");
    assertThat(remainder).isEqualByComparingTo("2");
  }

  @Test
  void stopsAsSoonAsTheRequestIsCoveredAndSkipsEmptySegments() {
    var segments = List.of(new Segment("empty", "x", BigDecimal.ZERO), new Segment("a", "x", money("5")),
        new Segment("never", "y", money("5")));
    List<String> draws = new ArrayList<>();
    BigDecimal remainder = CreditDrawdown.drain(segments, money("4"), Segment::remaining,
        (segment, amount) -> draws.add(segment.id() + "=" + amount.toPlainString()));
    assertThat(draws).containsExactly("a=4");
    assertThat(remainder).isZero();
  }

  @Test
  void evaluatesCapacityAfterPreviousDrawsOfTheSameLot() {
    // Two segments of the same lot: the second sees what the first already consumed.
    Map<String, BigDecimal> unconsumed = new HashMap<>(Map.of("x", money("4")));
    var segments = List.of(new Segment("a", "x", money("3")), new Segment("b", "x", money("3")));
    List<String> draws = new ArrayList<>();
    BigDecimal remainder = CreditDrawdown.drain(segments, money("6"),
        segment -> segment.remaining().min(unconsumed.get(segment.lot())),
        (segment, amount) -> {
          draws.add(segment.id() + "=" + amount.toPlainString());
          unconsumed.merge(segment.lot(), amount.negate(), BigDecimal::add);
        });
    assertThat(draws).containsExactly("a=3", "b=1");
    assertThat(remainder).isEqualByComparingTo("2");
  }

  @Test
  void restitutionMustFindEveryUnitItReturns() {
    var segments = List.of(new Segment("a", "x", money("1")));
    List<BigDecimal> draws = new ArrayList<>();
    assertThatThrownBy(() -> CreditDrawdown.drainExactly(segments, money("2"), Segment::remaining,
        (segment, amount) -> draws.add(amount)))
        .isInstanceOf(EconomicFailure.class)
        .hasMessage(EconomicFailure.Reason.INVALID_EVIDENCE.name());
    CreditDrawdown.drainExactly(segments, money("1"), Segment::remaining, (segment, amount) -> draws.add(amount));
    assertThat(draws).hasSize(2);
  }

  @Test
  void nothingToAttributeDrawsNothing() {
    List<String> draws = new ArrayList<>();
    assertThat(CreditDrawdown.drain(List.of(new Segment("a", "x", money("1"))), BigDecimal.ZERO,
        Segment::remaining, (segment, amount) -> draws.add(segment.id()))).isZero();
    assertThat(draws).isEmpty();
  }

  private static BigDecimal money(String value) {
    return new BigDecimal(value);
  }
}
