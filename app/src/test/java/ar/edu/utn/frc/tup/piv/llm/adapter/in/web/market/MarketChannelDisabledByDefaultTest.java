package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.OrganizationServiceToken;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.market.AccountingHoldVerifier;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.market.VerifiedMarketPurchaseEvidence;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketPurchaseEvidencePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketCreditChannelService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;

/** The B8 channel is absent unless explicitly enabled; enabling it registers
 * exactly one monetary verifier, the Accounting adapter. */
class MarketChannelDisabledByDefaultTest {
  private final ApplicationContextRunner runner = new ApplicationContextRunner()
      .withBean(MarketCapacityPort.class, () -> mock(MarketCapacityPort.class))
      .withBean(MarketChannelPort.class, () -> mock(MarketChannelPort.class))
      .withBean(RestClient.Builder.class, RestClient::builder)
      .withBean(OrganizationServiceToken.class, () -> mock(OrganizationServiceToken.class))
      .withPropertyValues("app.gateway-url=http://gateway.test")
      .withUserConfiguration(MarketCreditChannelController.class, MarketCreditChannelAdvice.class,
          MarketChannelAuthorization.class, MarketCreditChannelService.class, VerifiedMarketPurchaseEvidence.class,
          AccountingHoldVerifier.class);

  @Test
  void noRouteServiceOrEvidenceExistsByDefault() {
    runner.run(context -> {
      assertThat(context).doesNotHaveBean(MarketCreditChannelController.class);
      assertThat(context).doesNotHaveBean(MarketCreditChannelService.class);
      assertThat(context).doesNotHaveBean(MarketPurchaseEvidencePort.class);
      assertThat(context).doesNotHaveBean(MonetaryDebitVerificationPort.class);
    });
    runner.withPropertyValues("llm.credits.market.enabled=false")
        .run(context -> assertThat(context).doesNotHaveBean(MarketCreditChannelController.class));
  }

  @Test
  void enablingTheFlagRegistersTheAccountingVerifierOnly() {
    runner.withPropertyValues("llm.credits.market.enabled=true").run(context -> {
      assertThat(context).hasSingleBean(MarketCreditChannelController.class);
      assertThat(context).hasSingleBean(MarketPurchaseEvidencePort.class);
      assertThat(context).hasSingleBean(MonetaryDebitVerificationPort.class);
      assertThat(context.getBean(MonetaryDebitVerificationPort.class)).isInstanceOf(AccountingHoldVerifier.class);
    });
  }

  @Test
  void approvedServiceAndAuthoritiesAloneDoNotEnableTheChannel() {
    runner.withPropertyValues("llm.credits.market.allowed-services=market-service",
        "llm.credits.market.purchase-authority=llm.credit-purchase.manage",
        "llm.credits.market.pool-authority=llm.credit-pool.manage")
        .run(context -> {
          assertThat(context).doesNotHaveBean(MarketCreditChannelController.class);
          assertThat(context).doesNotHaveBean(MarketCreditChannelService.class);
          assertThat(context).doesNotHaveBean(MonetaryDebitVerificationPort.class);
        });
  }
}
