package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Configuración del AI Gateway (`llm.gateway.resilience.*` y
 * `llm.gateway.pricing.*`). Los defaults son los de {@link
 * GatewayPolicy#defaults()}, así que sin configurar nada el comportamiento no
 * cambia. */
@Component
@ConfigurationProperties(prefix = "llm.gateway")
public class GatewayProperties {
  /** Configuración de reintentos/circuit breaker. */
  private final Resilience resilience;
  /** Precios por proveedor (`llm.gateway.pricing.*`). */
  private final Pricing pricing;
  /** Límites exclusivos de la operación TUTOR. */
  private final Tutor tutor;

  /** Crea propiedades con las configuraciones predeterminadas. */
  public GatewayProperties() {
    this(new Resilience(), new Pricing(), new Tutor());
  }

  GatewayProperties(Resilience resilienceParam, Pricing pricingParam) {
    this(resilienceParam, pricingParam, new Tutor());
  }

  GatewayProperties(Resilience resilienceParam, Pricing pricingParam, Tutor tutorParam) {
    this.resilience = resilienceParam;
    this.pricing = pricingParam;
    this.tutor = tutorParam;
  }

  /** @return configuración de resiliencia enlazada desde */
  public Resilience getResilience() {
    return resilience;
  }

  /** @return configuración de pricing enlazada desde `llm.gateway.pricing.*` */
  public Pricing getPricing() {
    return pricing;
  }

  /** @return límites de operación TUTOR */
  public Tutor getTutor() {
    return tutor;
  }

  /** @return política de reintentos/circuit breaker construida a partir */
  public GatewayPolicy policy() {
    return new GatewayPolicy(
        resilience.maxAttempts,
        Duration.ofMillis(resilience.backoffMs),
        resilience.breakerMinCalls,
        resilience.breakerFailureRate,
        Duration.ofSeconds(resilience.breakerOpenWaitS));
  }

  /** Propiedades de resiliencia enlazables por Spring Boot desde
   * `llm.gateway.resilience.*`. */
  public static class Resilience {
    /** Intentos máximos por llamada (incluyendo el primero). */
    private int maxAttempts = GatewayPolicy.DEFAULT_MAX_ATTEMPTS;
    /** Espera entre reintentos, en milisegundos. */
    private long backoffMs = GatewayPolicy.DEFAULT_BACKOFF_MS;
    /** Llamadas mínimas antes de que el circuit breaker evalúe la tasa de
     * fallos. */
    private int breakerMinCalls = GatewayPolicy.DEFAULT_BREAKER_MIN_CALLS;
    /** Tasa de fallos (%) que abre el circuit breaker. */
    private float breakerFailureRate = GatewayPolicy.DEFAULT_BREAKER_FAILURE_RATE;
    /** Tiempo que el circuit breaker permanece abierto antes de volver a probar,
     * en segundos. */
    private long breakerOpenWaitS = GatewayPolicy.DEFAULT_BREAKER_OPEN_WAIT_SECONDS;

    /** @param v intentos máximos deseados; se fuerza un mínimo de 1 */
    public void setMaxAttempts(int v) {
      this.maxAttempts = Math.max(1, v);
    }

    /** @param v backoff deseado en milisegundos; se fuerza un mínimo de 0 */
    public void setBackoffMs(long v) {
      this.backoffMs = Math.max(0, v);
    }

    /** @param v llamadas mínimas deseadas antes de evaluar el breaker */
    public void setBreakerMinCalls(int v) {
      this.breakerMinCalls = Math.max(1, v);
    }

    /** @param v tasa de fallos (%) que abre el breaker */
    public void setBreakerFailureRate(float v) {
      this.breakerFailureRate = v;
    }

    /** @param v segundos deseados en estado abierto; se fuerza un mínimo de 1 */
    public void setBreakerOpenWaitS(long v) {
      this.breakerOpenWaitS = Math.max(1, v);
    }
  }

  /** Propiedades de pricing enlazables por Spring Boot desde
   * `llm.gateway.pricing.*`. */
  public static class Pricing {
    /** Cota (USD) cada 1000 tokens de "openai-compatible", el proveedor con
     * el que se registra Groq: el precio de salida de gpt-oss-120b. */
    private static final double OPENAI_COMPATIBLE_USD_PER_1K_TOKENS = 0.0006;
    /** Precio en USD por cada 1000 tokens, por nombre de proveedor en
     * minúsculas (el providerKey del deployment). */
    private Map<String, Double> usdPer1kTokens =
        new HashMap<>(
            Map.of("openai-compatible", OPENAI_COMPATIBLE_USD_PER_1K_TOKENS, "fake", 0.0));

    /** @return precios por proveedor configurados actualmente */
    public Map<String, Double> getUsdPer1kTokens() {
      return usdPer1kTokens;
    }

    /** @param v nuevos precios por proveedor a aplicar */
    public void setUsdPer1kTokens(Map<String, Double> v) {
      this.usdPer1kTokens = v;
    }
  }

  /** Topes de candidatos examinados e intentos compartidos de TUTOR. */
  public static class Tutor {
    /** Límite acordado para candidatos e intentos. */
    private static final int DEFAULT_LIMIT = 3;
    /** Máximo de candidatos examinados. */
    private int maxCandidates = DEFAULT_LIMIT;
    /** Máximo de intentos Gateway. */
    private int maxAttempts = DEFAULT_LIMIT;
    /** Milisegundos que un candidato le deja al siguiente. */
    private long fallbackReserveMs;

    /** @return máximo de candidatos examinados */
    public int getMaxCandidates() {
      return maxCandidates;
    }

    /** @param value nuevo máximo, al menos uno */
    public void setMaxCandidates(int value) {
      maxCandidates = Math.max(1, value);
    }

    /** @return máximo de intentos Gateway en una operación */
    public int getMaxAttempts() {
      return maxAttempts;
    }

    /** @param value nuevo máximo, al menos uno */
    public void setMaxAttempts(int value) {
      maxAttempts = Math.max(1, value);
    }

    /** @return milisegundos que un candidato le deja al siguiente */
    public long getFallbackReserveMs() {
      return fallbackReserveMs;
    }

    /** @param value nueva reserva, nunca negativa */
    public void setFallbackReserveMs(long value) {
      fallbackReserveMs = Math.max(0L, value);
    }
  }
}
