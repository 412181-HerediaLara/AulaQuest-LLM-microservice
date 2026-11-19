package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.BulkTopUpResult;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.CoursePoolSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.Credit;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.CreditAmounts;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.CreditOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BulkCreditTopUpsTest {
  /** Mismas opciones que el ObjectMapper de Spring que recibe el adaptador. */
  private static final ObjectMapper SPRING_LIKE = JsonMapper.builder().findAndAddModules()
      .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
  /** Lector del replay: IdempotencyRepository relee con readTree sin opciones decimales. */
  private static final ObjectMapper STORE = new ObjectMapper();

  @Test
  void restrictedCapacityPreservesAccountingAvailableAndLegacyReplay() throws Exception {
    var pool = new CoursePoolSnapshot(BigDecimal.ONE, new BigDecimal("0.10"), new BigDecimal("0.80"),
        new BigDecimal("0.10"), 1, Instant.EPOCH, new BigDecimal("0.02"));
    var response = ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CreditCoursePoolResponse.from(UUID.randomUUID(), pool, false);
    assertThat(response.distributableCredits()).isEqualTo("2000");
    assertThat(pool.availableUsd()).isEqualByComparingTo("0.10");
    var stored = SPRING_LIKE.valueToTree(pool);
    ((com.fasterxml.jackson.databind.node.ObjectNode) stored).remove("distributableUsd");
    var legacy = SPRING_LIKE.treeToValue(stored, CoursePoolSnapshot.class);
    assertThat(legacy.distributableUsd()).isEqualByComparingTo("0.10");
    assertThat(legacy.availableUsd()).isEqualByComparingTo("0.10");
  }

  @Test
  void replayKeepsSixteenDigitPoolAmountsExact() throws Exception {
    var course = UUID.randomUUID();
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, UUID.randomUUID());
    var credit = new Credit(UUID.randomUUID(), account,
        new CreditAmounts(new BigDecimal("0.0500"), new BigDecimal("99999999.0500")),
        new CreditOrigin("PROFESSOR_TOP_UP", UUID.randomUUID(), null), "Ampliación",
        Instant.parse("2026-10-26T12:00:00.123456Z"));
    // Reserva de 8 decimales sobre una bolsa de 8 dígitos enteros: 16 dígitos significativos.
    var pool = new CoursePoolSnapshot(new BigDecimal("99999999.9999"), new BigDecimal("99999999.0500"),
        new BigDecimal("0.00000003"), new BigDecimal("0.94989997"), 1, Instant.parse("2026-10-26T12:00:01Z"));
    var original = new BulkTopUpResult(UUID.randomUUID(), course, List.of(credit), pool);
    var bigPool = new CoursePoolSnapshot(new BigDecimal("99999999.9999"), BigDecimal.ZERO,
        new BigDecimal("0.00000003"), new BigDecimal("99999999.00000002"), 1, pool.asOf());
    var big = new BulkTopUpResult(original.operationId(), course, List.of(credit), bigPool);

    var mapper = BulkCreditTopUps.exactAmounts(SPRING_LIKE);

    assertThat(roundTrip(mapper, original)).isEqualTo(original);
    assertThat(roundTrip(mapper, big).pool().availableUsd()).isEqualByComparingTo("99999999.00000002");
    assertThat(roundTrip(SPRING_LIKE, big).pool().availableUsd())
        .as("sin el formato texto el double pierde el último dígito")
        .isNotEqualByComparingTo("99999999.00000002");
  }

  private static BulkTopUpResult roundTrip(ObjectMapper mapper, BulkTopUpResult result) throws Exception {
    String stored = mapper.valueToTree(result).toString();
    return mapper.convertValue(STORE.readTree(stored), BulkTopUpResult.class);
  }
}
