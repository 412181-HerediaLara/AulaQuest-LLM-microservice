package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Los costos de los endpoints de uso salen como numeros planos, nunca 0E-8. */
class PlainDecimalSerializerTest {

  private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

  @Test
  void zeroAndTinyCostsAreWrittenWithoutExponent() throws Exception {
    var limit = new GatewayBudgetLimitResponse(10, new BigDecimal("10.00000000"));
    var snapshot =
        new GatewayBudgetSnapshotResponse(
            ModelFunction.TUTOR, LocalDate.of(2026, 10, 10), 2, new BigDecimal("0.00000000"), limit);

    String text = mapper.writeValueAsString(snapshot);

    assertThat(text).contains("\"cost_usd\":0.00000000").contains("\"max_cost_usd\":10.00000000");
    assertThat(text).doesNotContain("E-");
  }

  @Test
  void tinyValueKeepsItsDigitsAndStaysANumber() throws Exception {
    var limit = new GatewayBudgetLimitResponse(1, new BigDecimal("0.00000012"));

    JsonNode node = mapper.readTree(mapper.writeValueAsString(limit));

    assertThat(node.get("max_cost_usd").isNumber()).isTrue();
    assertThat(node.get("max_cost_usd").decimalValue()).isEqualByComparingTo("0.00000012");
    assertThat(mapper.writeValueAsString(limit)).contains("0.00000012").doesNotContain("E-");
  }

  @Test
  void usageSummaryAndCallRecordUseThePlainFormatToo() throws Exception {
    var summary =
        new GatewayUsageSummaryResponse(ModelFunction.EVALUATOR, 1, 0, 1, 1, new BigDecimal("0E-8"), 1.5);
    var snapshot = GatewayBudgetSnapshotResponse.from(
        new GatewayBudget.Snapshot(
            ModelFunction.TUTOR,
            LocalDate.of(2026, 10, 10),
            0,
            new BigDecimal("0.00000012"),
            new GatewayBudget.Limit(5, BigDecimal.TEN)));

    assertThat(mapper.writeValueAsString(summary)).contains("\"cost_usd\":0.00000000");
    assertThat(mapper.writeValueAsString(snapshot)).contains("\"cost_usd\":0.00000012");
  }
}
