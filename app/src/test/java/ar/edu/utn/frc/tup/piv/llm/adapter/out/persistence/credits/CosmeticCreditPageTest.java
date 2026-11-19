package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class CosmeticCreditPageTest {
  private static final Instant NOW = Instant.parse("2026-11-20T00:00:00Z");
  private static final CosmeticCreditPage.Keys<Row> KEYS = new CosmeticCreditPage.Keys<>(Row::at, Row::id);
  private static final String BINDING = CreditPageCursor.binding("cosmetic|test");
  private final List<Row> rows = List.of(row("e", 5), row("d", 4), row("c2", 3), row("c1", 3), row("b", 2), row("a", 1));

  @Test
  void pagesFollowTheNewestFirstOrderUntilTheLastOne() {
    var first = CosmeticCreditPage.page(rows, KEYS, new CosmeticCreditPage.Request(BINDING, null, null, 3), NOW);
    assertThat(first.items()).extracting(Row::id).containsExactly("e", "d", "c2");
    var second = CosmeticCreditPage.page(rows, KEYS, new CosmeticCreditPage.Request(BINDING, first.nextCursor(), null, 3), NOW);
    assertThat(second.items()).extracting(Row::id).containsExactly("c1", "b", "a");
    assertThat(second.nextCursor()).isNull();
  }

  @Test
  void rowsAfterTheFirstPageWatermarkStayOutOfTheWalk() {
    var first = CosmeticCreditPage.page(rows, KEYS, new CosmeticCreditPage.Request(BINDING, null, null, 2), NOW);
    var grown = new java.util.ArrayList<Row>();
    grown.add(new Row("late", NOW.plusSeconds(60)));
    grown.addAll(rows);
    var second = CosmeticCreditPage.page(grown, KEYS, new CosmeticCreditPage.Request(BINDING, first.nextCursor(), null, 10),
        NOW.plusSeconds(120));
    assertThat(second.items()).extracting(Row::id).containsExactly("c2", "c1", "b", "a");
  }

  @Test
  void thePeriodFiltersBeforePaging() {
    var period = new ConsumptionFilter(LocalDate.parse("2026-11-19"), LocalDate.parse("2026-11-19"), false);
    var inside = List.of(row("in", 2), new Row("out", Instant.parse("2026-11-18T23:59:59Z")));
    var page = CosmeticCreditPage.page(inside, KEYS, new CosmeticCreditPage.Request(BINDING, null, period, 10), NOW);
    assertThat(page.items()).extracting(Row::id).containsExactly("in");
  }

  @Test
  void aMissingAnchorOrAForeignCursorIsRejected() {
    var first = CosmeticCreditPage.page(rows, KEYS, new CosmeticCreditPage.Request(BINDING, null, null, 2), NOW);
    var withoutAnchor = rows.stream().filter(row -> !"d".equals(row.id())).toList();
    assertThatThrownBy(() -> CosmeticCreditPage.page(withoutAnchor, KEYS,
        new CosmeticCreditPage.Request(BINDING, first.nextCursor(), null, 2), NOW))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> CosmeticCreditPage.page(rows, KEYS,
        new CosmeticCreditPage.Request(CreditPageCursor.binding("other"), first.nextCursor(), null, 2), NOW))
        .isInstanceOf(InvalidConsumptionParameterException.class);
  }

  private static Row row(String id, int minute) {
    return new Row(id, Instant.parse("2026-11-19T12:00:00Z").plusSeconds(minute * 60L));
  }

  private record Row(String id, Instant at) { }
}
