package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** C7 contra la base real: la reserva atómica no pasa del tope, se libera si la llamada no generó y se ajusta al costo
 * real al terminar. */
class FallbackSpendRepositoryIT extends AbstractIntegrationIT {
  private static final BigDecimal CAP = new BigDecimal("5.00");
  private static final int THREADS = 24;

  @Autowired private FallbackSpendPort ledger;
  @Autowired private JdbcTemplate jdbc;

  private static FallbackSpendPort.Key freshKey() {
    return new FallbackSpendPort.Key(UUID.randomUUID(), UUID.randomUUID(), ModelFunction.TUTOR, "2026-11");
  }

  @Test
  void manyThreadsReservingAtOnceNeverGoPastTheCap() throws Exception {
    var key = freshKey();
    var pool = Executors.newFixedThreadPool(THREADS);
    var start = new CountDownLatch(1);
    var results = new ArrayList<Future<Boolean>>();
    for (int i = 0; i < THREADS; i++) {
      results.add(pool.submit(() -> {
        start.await();
        return ledger.reserve(key, CAP, BigDecimal.ONE);
      }));
    }
    start.countDown();
    long granted = 0;
    for (var result : results) {
      granted += result.get() ? 1 : 0;
    }
    pool.shutdown();

    assertThat(granted).as("reservas concedidas con tope 5 y monto 1").isEqualTo(5);
    assertThat(ledger.available(key, CAP)).as("no queda lugar").isEqualByComparingTo("0");
    assertThat(reserved(key)).as("reservado en la fila").isEqualByComparingTo("5");
  }

  @Test
  void releasingAReservationGivesTheRoomBackWithoutChargingIt() {
    var key = freshKey();
    assertThat(ledger.reserve(key, CAP, new BigDecimal("4.00"))).isTrue();
    assertThat(ledger.reserve(key, CAP, new BigDecimal("2.00"))).as("4 + 2 pasa de 5").isFalse();

    ledger.release(key, new BigDecimal("4.00"));

    assertThat(spent(key)).as("liberar no cobra").isEqualByComparingTo("0");
    assertThat(ledger.available(key, CAP)).isEqualByComparingTo("5.00");
    assertThat(ledger.reserve(key, CAP, new BigDecimal("2.00"))).as("ya entra").isTrue();
  }

  @Test
  void settlingChargesTheRealCostAndFreesTheRestOfTheReservation() {
    var key = freshKey();
    assertThat(ledger.reserve(key, CAP, new BigDecimal("3.00"))).isTrue();

    ledger.settle(key, new BigDecimal("3.00"), new BigDecimal("1.25"));

    assertThat(spent(key)).as("costo real").isEqualByComparingTo("1.25");
    assertThat(reserved(key)).as("reserva devuelta").isEqualByComparingTo("0");
    assertThat(ledger.available(key, CAP)).isEqualByComparingTo("3.75");
  }

  @Test
  void anUncertainCallPaysWhatWasReservedAndARealCostAboveTheCapIsStillRecorded() {
    var key = freshKey();
    assertThat(ledger.reserve(key, CAP, new BigDecimal("5.00"))).isTrue();

    ledger.settle(key, new BigDecimal("5.00"), new BigDecimal("5.00"));
    assertThat(spent(key)).as("timeout: se cobra lo reservado").isEqualByComparingTo("5.00");
    assertThat(ledger.reserve(key, CAP, new BigDecimal("0.01"))).as("tope agotado").isFalse();

    var over = freshKey();
    assertThat(ledger.reserve(over, CAP, new BigDecimal("1.00"))).isTrue();
    ledger.settle(over, new BigDecimal("1.00"), new BigDecimal("6.00"));
    assertThat(spent(over)).as("el costo real se registra aunque pase del tope").isEqualByComparingTo("6.00");
    assertThat(ledger.available(over, CAP)).isEqualByComparingTo("0");
  }

  private BigDecimal spent(FallbackSpendPort.Key key) {
    return column("spent_usd", key);
  }

  private BigDecimal reserved(FallbackSpendPort.Key key) {
    return column("reserved_usd", key);
  }

  private BigDecimal column(String column, FallbackSpendPort.Key key) {
    return jdbc.queryForObject("select " + column + " from llm.course_fallback_spend where organization_id=? and "
        + "course_cohort_id=? and function='tutor' and period_key=?", BigDecimal.class, key.organizationId(),
        key.courseCohortId(), key.periodKey());
  }
}
