package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.DailyQuota;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.RetryPolicy;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuración del trabajo de generación ({@code llm.generator.jobs.*}). Con
 * {@code enabled=true} hace falta un bean {@code GeneratorMaterialPort} y el
 * generador es simulado (ver docs/registro, 2026-10-02).
 */
@Component
@ConfigurationProperties(prefix = "llm.generator.jobs")
public class GenerationJobProperties {
  /** Intentos totales por defecto. */
  private static final int DEFAULT_MAX_ATTEMPTS = 3;
  /** Segundos de espera por defecto tras el primer fallo. */
  private static final long DEFAULT_RETRY_DELAY_SECONDS = 30;
  /** Minutos por defecto de un intento antes de retomar el pedido. */
  private static final long DEFAULT_MAX_RUNNING_MINUTES = 10;

  /** Pedidos por día y por docente en cada curso-cohorte, por defecto. */
  private static final int DEFAULT_DAILY_QUOTA = 3;

  /** Productor por defecto: el simulado de la primera entrega. */
  private static final String PRODUCER_SIMULATED = "simulated";

  /** Pedidos que un docente puede hacer por día en un curso-cohorte. */
  private int dailyLimit = DEFAULT_DAILY_QUOTA;
  /**
   * Productor de contenido: {@code simulated} (por defecto), {@code real} o
   * {@code demo} (material en memoria y solo el proveedor fake).
   */
  private String producer = PRODUCER_SIMULATED;
  /** Intentos totales por pedido. */
  private int maxAttempts = DEFAULT_MAX_ATTEMPTS;
  /** Espera tras el primer fallo; se duplica en cada intento. */
  private Duration retryDelay = Duration.ofSeconds(DEFAULT_RETRY_DELAY_SECONDS);
  /** Tiempo máximo de un intento antes de retomar el pedido. */
  private Duration maxRunning = Duration.ofMinutes(DEFAULT_MAX_RUNNING_MINUTES);
  /** Demora del generador simulado, para ver el estado generando. */
  private Duration simulatedDelay;

  /** Crea las propiedades con los valores por defecto. */
  public GenerationJobProperties() {
    this.simulatedDelay = Duration.ZERO;
  }

  /** @return política de reintentos; falla si la configuración es incoherente */
  public RetryPolicy retryPolicy() {
    return new RetryPolicy(maxAttempts, retryDelay, maxRunning);
  }

  /** @return cupo diario; falla si la configuración es incoherente */
  public DailyQuota dailyQuota() {
    return new DailyQuota(dailyLimit);
  }

  /** @return pedidos por día de un docente en un curso-cohorte */
  public int getDailyQuota() {
    return dailyLimit;
  }

  /** @param v pedidos por día de un docente en un curso-cohorte */
  public void setDailyQuota(int v) {
    this.dailyLimit = v;
  }

  /** @return demora del generador simulado */
  public Duration getSimulatedDelay() {
    return simulatedDelay;
  }

  /** @return productor de contenido: {@code simulated} o {@code real} */
  public String getProducer() {
    return producer;
  }

  /** @param v productor de contenido: {@code simulated} o {@code real} */
  public void setProducer(String v) {
    this.producer = v;
  }

  /** @param v intentos totales por pedido */
  public void setMaxAttempts(int v) {
    this.maxAttempts = v;
  }

  /** @param v espera tras el primer fallo */
  public void setRetryDelay(Duration v) {
    this.retryDelay = v;
  }

  /** @param v tiempo máximo de un intento */
  public void setMaxRunning(Duration v) {
    this.maxRunning = v;
  }

  /** @param v demora del generador simulado */
  public void setSimulatedDelay(Duration v) {
    this.simulatedDelay = v;
  }
}
