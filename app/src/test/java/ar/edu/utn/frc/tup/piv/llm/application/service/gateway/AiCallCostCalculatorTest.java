package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiModelPrice;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;

class AiCallCostCalculatorTest {

  private static final Instant T0 = Instant.parse("2026-10-10T10:00:00Z");

  private static GatewayProperties propsWith(String provider, double price) {
    var props = new GatewayProperties();
    var prices = new HashMap<String, Double>();
    prices.put(provider, price);
    props.getPricing().setUsdPer1kTokens(prices);
    return props;
  }

  private static final class MutableClock extends Clock {
    private Instant now = T0;

    @Override
    public java.time.ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }

  // Un modelo sin precio cuesta 0: se avisa una sola vez por modelo, no por llamada.
  @Test
  void certifiedLocalModelNeedsNoCatalogPriceOrWarning() {
    var providers = mock(ProviderAvailabilityPort.class);
    var prices = mock(AiModelPricePort.class);
    when(providers.isNonBillableLocalModel("onnx-local", "multilingual-e5-base")).thenReturn(true);
    var calculator = new AiCallCostCalculator(propsWith("onnx-local", 1.0), prices, providers);
    var logger = (Logger) LoggerFactory.getLogger(AiCallCostCalculator.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      assertThat(calculator.cost("onnx-local", "multilingual-e5-base", 100, 50)).isZero();
      verifyNoInteractions(prices);
    } finally {
      logger.detachAppender(appender);
    }
    assertThat(appender.list).isEmpty();
  }

  @Test
  void unverifiedLocalModelStillWarnsWithAZeroFallback() {
    var providers = mock(ProviderAvailabilityPort.class);
    var calculator = new AiCallCostCalculator(propsWith("onnx-local", 0.0), null, providers);
    var logger = (Logger) LoggerFactory.getLogger(AiCallCostCalculator.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      assertThat(calculator.cost("onnx-local", "misconfigured", 100, 50)).isZero();
    } finally {
      logger.detachAppender(appender);
    }
    assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
        .containsExactly("event=ai_model_price_missing provider=onnx-local model=misconfigured"
            + " pricing_source=PROVIDER_FALLBACK legacy_cost_only=true");
  }

  @Test
  void aModelWithoutAnyPriceIsWarnedAboutOnlyOnce() {
    var calculator = new AiCallCostCalculator(propsWith("priced", 0.0006), null);
    var logger = (Logger) LoggerFactory.getLogger(AiCallCostCalculator.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      assertThat(calculator.cost("anthropic", "claude-x", 100, 50)).isZero();
      assertThat(calculator.cost("anthropic", "claude-x", 100, 50)).isZero();
      assertThat(calculator.cost("anthropic", "claude-y", 100, 50)).isZero();
    } finally {
      logger.detachAppender(appender);
    }

    assertThat(appender.list)
        .extracting(ILoggingEvent::getFormattedMessage)
        .containsExactly(
            "event=ai_model_price_missing provider=anthropic model=claude-x pricing_source=MISSING"
                + " legacy_cost_only=true",
            "event=ai_model_price_missing provider=anthropic model=claude-y pricing_source=MISSING"
                + " legacy_cost_only=true");
  }

  // Incluso una tarifa deliberadamente gratuita sigue siendo fallback, no precio del modelo.
  @Test
  void aConfiguredZeroFallbackIsExplicitlyIdentified() {
    var calculator = new AiCallCostCalculator(propsWith("fake", 0.0), null);
    var logger = (Logger) LoggerFactory.getLogger(AiCallCostCalculator.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      calculator.cost("fake", "fake-model", 100, 50);
    } finally {
      logger.detachAppender(appender);
    }

    assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
        .containsExactly("event=ai_model_price_missing provider=fake model=fake-model"
            + " pricing_source=PROVIDER_FALLBACK legacy_cost_only=true");
  }

  @Test
  void providerFallbackWarnsOncePerModelWithoutChangingDecimalCost() {
    var calculator = new AiCallCostCalculator(propsWith("openai-compatible", 0.0006), null);
    var logger = (Logger) LoggerFactory.getLogger(AiCallCostCalculator.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      assertThat(calculator.cost("OPENAI-COMPATIBLE", "new-model", 675, 85))
          .isEqualByComparingTo("0.00045600");
      calculator.cost("openai-compatible", "new-model", 675, 85);
    } finally {
      logger.detachAppender(appender);
    }
    assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
        .containsExactly("event=ai_model_price_missing provider=openai-compatible model=new-model"
            + " pricing_source=PROVIDER_FALLBACK legacy_cost_only=true");
  }

  @Test
  void effectiveModelPriceDoesNotEmitAFallbackWarning() {
    AiModelPricePort prices = (provider, model, at) ->
        Optional.of(new AiModelPrice(new BigDecimal("0.001"), new BigDecimal("0.003")));
    var calculator = new AiCallCostCalculator(propsWith("acme", 1.0), prices);
    var logger = (Logger) LoggerFactory.getLogger(AiCallCostCalculator.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      assertThat(calculator.cost("acme", "model", 1000, 1000)).isEqualByComparingTo("0.004");
    } finally {
      logger.detachAppender(appender);
    }
    assertThat(appender.list).isEmpty();
  }

  @Test
  void missingPriceWarningCannotInjectControlCharactersIntoLogs() {
    var calculator = new AiCallCostCalculator(propsWith("acme", 0.0006), null);
    var logger = (Logger) LoggerFactory.getLogger(AiCallCostCalculator.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      calculator.cost("acme", "model\r\nforged", 100, 0);
    } finally {
      logger.detachAppender(appender);
    }
    assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
        .containsExactly("event=ai_model_price_missing provider=acme model=model__forged"
            + " pricing_source=PROVIDER_FALLBACK legacy_cost_only=true");
  }

  @Test
  void providerPriceGivesExactDecimalWithEightDecimals() {
    var calculator = new AiCallCostCalculator(propsWith("acme", 0.0006), null);

    assertThat(calculator.cost("ACME", "m", 675, 85)).isEqualByComparingTo("0.000456");
    assertThat(calculator.cost("acme", null, 1000, 0)).isEqualByComparingTo("0.0006");
    assertThat(calculator.cost("acme", null, 1, 0).scale()).isEqualTo(AiCallCostCalculator.COST_SCALE);
  }

  @Test
  void unknownOrNullProviderCostsNothing() {
    var calculator = new AiCallCostCalculator(new GatewayProperties(), null);

    assertThat(calculator.cost("desconocido", "m", 500, 500)).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(calculator.cost(null, null, 500, 500)).isEqualByComparingTo(BigDecimal.ZERO);
  }

  @Test
  void modelPriceFromTableOverridesProviderPriceAndSeparatesInputFromOutput() {
    AiModelPricePort prices =
        (provider, model, at) ->
            "gpt".equals(model)
                ? Optional.of(new AiModelPrice(new BigDecimal("0.001"), new BigDecimal("0.003")))
                : Optional.empty();
    var calculator = new AiCallCostCalculator(propsWith("acme", 1.0), prices);

    assertThat(calculator.cost("acme", "gpt", 1000, 1000)).isEqualByComparingTo("0.004");
    assertThat(calculator.cost("acme", "otro", 1000, 1000)).isEqualByComparingTo("2");
  }

  @Test
  void tablePriceIsCachedUntilItExpires() {
    var calls = new AtomicInteger();
    var clock = new MutableClock();
    AiModelPricePort prices =
        (provider, model, at) -> {
          calls.incrementAndGet();
          return Optional.of(new AiModelPrice(BigDecimal.ONE, BigDecimal.ONE));
        };
    var calculator = new AiCallCostCalculator(new GatewayProperties(), prices, clock);

    calculator.cost("acme", "m", 10, 10);
    calculator.cost("acme", "m", 10, 10);
    assertThat(calls).hasValue(1);

    clock.now = T0.plusSeconds(61);
    calculator.cost("acme", "m", 10, 10);
    assertThat(calls).hasValue(2);
  }

  @Test
  void databaseFailureFallsBackToProviderPriceThenToLastKnownTablePrice() {
    var clock = new MutableClock();
    var fail = new java.util.concurrent.atomic.AtomicBoolean(false);
    AiModelPricePort prices =
        (provider, model, at) -> {
          if (fail.get()) {
            throw new DataAccessResourceFailureException("down");
          }
          return Optional.of(new AiModelPrice(new BigDecimal("2"), new BigDecimal("2")));
        };
    var calculator = new AiCallCostCalculator(propsWith("acme", 1.0), prices, clock);

    assertThat(calculator.cost("acme", "m", 1000, 0)).isEqualByComparingTo("2");
    fail.set(true);
    clock.now = T0.plusSeconds(120);
    assertThat(calculator.cost("acme", "m", 1000, 0)).isEqualByComparingTo("2");
    assertThat(calculator.cost("acme", "nuevo", 1000, 0)).isEqualByComparingTo("1");
  }

  @Test
  void defaultSpringConstructorUsesTheSystemClock() {
    Map<String, Double> none = Map.of();
    var props = new GatewayProperties();
    props.getPricing().setUsdPer1kTokens(new HashMap<>(none));
    assertThat(new AiCallCostCalculator(props, null).cost("x", "y", 5, 5)).isEqualByComparingTo("0");
  }
}
