package ar.edu.utn.frc.tup.piv.llm.application.service.credits.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CreditCoursePoolResponse;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditEconomyModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.CoursePoolSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class MarketSalesAvailabilityTest {
  private final UUID course = UUID.randomUUID();
  private final CreditEconomyModePort modes = mock(CreditEconomyModePort.class);

  @Test
  void salesRequireTheMarketChannelAndAManagedCohort() {
    when(modes.managed(course)).thenReturn(true);
    assertThat(new MarketSalesAvailability(modes, true).enabled(course)).isTrue();
    when(modes.managed(course)).thenReturn(false);
    assertThat(new MarketSalesAvailability(modes, true).enabled(course)).isFalse();
  }

  @Test
  void aDisabledChannelNeverReadsTheCohortMode() {
    assertThat(new MarketSalesAvailability(modes, false).enabled(course)).isFalse();
    verifyNoInteractions(modes);
  }

  @Test
  void anUnreadableModeAnswersFalseInsteadOfFailingThePoolRead() {
    when(modes.managed(course)).thenThrow(new DataAccessResourceFailureException("synthetic"));
    assertThat(new MarketSalesAvailability(modes, true).enabled(course)).isFalse();
  }

  @Test
  void thePoolPublishesTheAdditiveFlagNextToTheDistributableCapacity() throws Exception {
    var pool = new CoursePoolSnapshot(BigDecimal.ONE, new BigDecimal("0.10"), BigDecimal.ZERO,
        new BigDecimal("0.90"), 1, Instant.EPOCH, new BigDecimal("0.50"));
    var json = new ObjectMapper().registerModule(new JavaTimeModule());
    var enabled = json.readTree(json.writeValueAsString(CreditCoursePoolResponse.from(course, pool, true)));
    assertThat(enabled.get("market_sales_enabled").asBoolean()).isTrue();
    assertThat(enabled.get("distributable_credits").asText()).isEqualTo("50000");
    var disabled = json.readTree(json.writeValueAsString(CreditCoursePoolResponse.from(course, pool, false)));
    assertThat(disabled.get("market_sales_enabled").asBoolean()).isFalse();
  }
}
