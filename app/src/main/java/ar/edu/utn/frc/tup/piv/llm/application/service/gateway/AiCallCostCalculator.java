package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiModelPrice;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/** Calcula el costo exacto (BigDecimal) de una llamada de IA.
 * Usa el precio por modelo de la tabla {@code ai_model_price} y, si el modelo
 * no tiene precio, el precio por proveedor de la configuracion
 * ({@code llm.gateway.pricing.usd-per-1k-tokens}). Los precios de la tabla se
 * cachean unos segundos. */
@Component
public class AiCallCostCalculator {
  /** Decimales del costo calculado. */
  public static final int COST_SCALE = 8;
  /** Logger de fallos y uso de tarifas informativas. */
  private static final Logger LOG =
      LoggerFactory.getLogger(AiCallCostCalculator.class);
  /** Tokens que cubre cada precio configurado. */
  private static final BigDecimal TOKENS_PER_PRICE_UNIT =
      BigDecimal.valueOf(1000);
  /** Vigencia de un precio leido de la tabla antes de releerlo. */
  private static final Duration CACHE_TTL = Duration.ofSeconds(60);
  /** Precio por proveedor (USD cada 1000 tokens), de la configuracion. */
  private final Map<String, Double> providerUsdPer1k;
  /** Precios por modelo, o {@code null} si no hay tabla disponible. */
  private final AiModelPricePort prices;
  /** Certificación del motor local instalado; no se infiere del precio. */
  private final ProviderAvailabilityPort providers;
  /** Reloj, inyectable para pruebas. */
  private final Clock clock;
  /** Precios ya leidos de la tabla, por proveedor y modelo. */
  private final Map<String, CachedPrice> cache = new ConcurrentHashMap<>();
  /** Proveedor y modelo ya avisados por no tener precio. */
  private final Set<String> unpriced = ConcurrentHashMap.newKeySet();

  /** Sin chequeo de cómputo local: usa precios de tabla o de proveedor.
   * @param properties configuracion con los precios por proveedor
   * @param pricesParam precios por modelo, opcional */
  public AiCallCostCalculator(
      GatewayProperties properties,
      @Autowired(required = false) AiModelPricePort pricesParam) {
    this(properties, pricesParam, Clock.systemUTC());
  }

  /** @param properties configuración de precios
   * @param pricesParam catálogo opcional
   * @param providersParam motores instalados */
  @Autowired
  public AiCallCostCalculator(GatewayProperties properties,
      @Autowired(required = false) AiModelPricePort pricesParam,
      ProviderAvailabilityPort providersParam) {
    this(properties, pricesParam, Clock.systemUTC(), providersParam);
  }

  AiCallCostCalculator(
      GatewayProperties properties,
      AiModelPricePort pricesParam,
      Clock clockParam) {
    this(properties, pricesParam, clockParam, null);
  }

  private AiCallCostCalculator(GatewayProperties properties, AiModelPricePort pricesParam,
      Clock clockParam, ProviderAvailabilityPort providersParam) {
    this.providers = providersParam;
    this.providerUsdPer1k = properties.getPricing().getUsdPer1kTokens();
    this.prices = pricesParam;
    this.clock = clockParam;
  }

  /** @param provider proveedor usado
   * @param model modelo usado, o {@code null} si no se conoce
   * @param inputTokens tokens de entrada
   * @param outputTokens tokens de salida
   * @return costo en USD con {@value #COST_SCALE} decimales */
  public BigDecimal cost(
      String provider, String model, int inputTokens, int outputTokens) {
    String providerKey =
        provider == null ? "" : provider.toLowerCase(Locale.ROOT);
    if (providers != null && providers.isNonBillableLocalModel(providerKey, model)) {
      return BigDecimal.ZERO.setScale(COST_SCALE);
    }
    Optional<AiModelPrice> tablePrice =
        model == null ? Optional.empty() : tablePrice(providerKey, model);
    BigDecimal usd;
    if (tablePrice.isPresent()) {
      AiModelPrice price = tablePrice.get();
      usd =
          price.usdPer1kInput()
              .multiply(BigDecimal.valueOf(inputTokens))
              .add(price.usdPer1kOutput().multiply(BigDecimal.valueOf(outputTokens)));
    } else {
      if (unpriced.add(providerKey + '|' + model)) {
        String source = providerUsdPer1k.containsKey(providerKey) ? "PROVIDER_FALLBACK" : "MISSING";
        LOG.warn("event=ai_model_price_missing provider={} model={} pricing_source={}"
                + " legacy_cost_only=true",
            logIdentifier(providerKey), logIdentifier(model), source);
      }
      BigDecimal flat =
          BigDecimal.valueOf(providerUsdPer1k.getOrDefault(providerKey, 0.0));
      usd = flat.multiply(BigDecimal.valueOf((long) inputTokens + outputTokens));
    }
    return usd.divide(TOKENS_PER_PRICE_UNIT, COST_SCALE, RoundingMode.HALF_UP);
  }

  private static String logIdentifier(String value) {
    return value == null ? "unknown" : value.replaceAll("[\\p{Cntrl}]", "_");
  }

  private Optional<AiModelPrice> tablePrice(String providerKey, String model) {
    if (prices == null) {
      return Optional.empty();
    }
    Instant now = clock.instant();
    String key = providerKey + '|' + model;
    CachedPrice cached = cache.get(key);
    if (cached != null && cached.expiresAt().isAfter(now)) {
      return cached.price();
    }
    try {
      Optional<AiModelPrice> found = prices.findEffective(providerKey, model, now);
      cache.put(key, new CachedPrice(found, now.plus(CACHE_TTL)));
      return found;
    } catch (DataAccessException exception) {
      LOG.warn("No se pudo leer el precio provider={} model={}", providerKey, model);
      return cached == null ? Optional.empty() : cached.price();
    }
  }

  /** Precio leido de la tabla con su vencimiento en cache.
   * @param price precio vigente, o vacio si el modelo no tiene
   * @param expiresAt instante a partir del cual debe releerse */
  private record CachedPrice(Optional<AiModelPrice> price, Instant expiresAt) { }
}
