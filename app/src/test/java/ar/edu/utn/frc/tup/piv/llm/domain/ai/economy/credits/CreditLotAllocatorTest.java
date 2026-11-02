package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Funding age survives transfers and freezing never steals another source's capacity. */
class CreditLotAllocatorTest {
  @Test
  void arbitraryInputOrderUsesFundingAgeAndDurableTieBreaks() {
    var oldest = lot(1, 1, true, "0.30");
    var newest = lot(2, 1, true, "0.20");
    var fragments = CreditLotAllocator.reserve(List.of(newest, oldest), new BigDecimal("0.35"));
    assertThat(fragments).containsExactly(new CreditLotAllocator.Fragment(oldest.id(), new BigDecimal("0.30")),
        new CreditLotAllocator.Fragment(newest.id(), new BigDecimal("0.05")));
    assertThat(oldest.freeUsd()).isEqualByComparingTo("0.30");
  }

  @Test
  void frozenCapacityCannotSatisfyAReservationAndNoPartialSelectionEscapes() {
    var frozen = lot(1, 1, false, "1");
    var active = lot(2, 1, true, "0.2");
    assertThatThrownBy(() -> CreditLotAllocator.reserve(List.of(frozen, active), new BigDecimal("0.3")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(CreditLotAllocator.reserve(List.of(frozen, active), new BigDecimal("0.2")))
        .containsExactly(new CreditLotAllocator.Fragment(active.id(), new BigDecimal("0.2")));
  }

  @Test
  void equalFundingSequencesUseLotSequenceAndPreserveSubCentPrecision() {
    var first = lot(1, 1, true, "0.00000001");
    var second = lot(1, 2, true, "0.00000002");
    assertThat(CreditLotAllocator.reserve(List.of(second, first), new BigDecimal("0.00000002")))
        .containsExactly(new CreditLotAllocator.Fragment(first.id(), new BigDecimal("0.00000001")),
            new CreditLotAllocator.Fragment(second.id(), new BigDecimal("0.00000001")));
    assertThat(CreditLotAllocator.reserve(List.of(), BigDecimal.ZERO)).isEmpty();
  }

  @Test
  void duplicateIdentitiesAndInvalidMoneyNeverCreateCapacity() {
    var lot = lot(1, 1, true, "1");
    assertThatThrownBy(() -> CreditLotAllocator.reserve(List.of(lot, lot), new BigDecimal("2")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CreditLotAllocator.reserve(List.of(lot), new BigDecimal("-1")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CreditLotAllocator.Fragment(lot.id(), BigDecimal.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> lot(-1, 1, true, "1")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void withdrawalsSelectNewestFreeLotsWithoutChangingTheirAge() {
    var oldest = lot(1, 1, true, "0.30");
    var newest = lot(2, 1, true, "0.20");
    assertThat(CreditLotAllocator.withdraw(List.of(oldest, newest), new BigDecimal("0.25")))
        .containsExactly(new CreditLotAllocator.Fragment(newest.id(), new BigDecimal("0.20")),
            new CreditLotAllocator.Fragment(oldest.id(), new BigDecimal("0.05")));
    assertThat(newest.fundingSequence()).isEqualTo(2);
  }

  private static CreditLotAllocator.Lot lot(long funding, long sequence, boolean active, String amount) {
    return new CreditLotAllocator.Lot(UUID.randomUUID(), Instant.EPOCH, funding, sequence, new BigDecimal(amount), active);
  }
}
