package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/** Precio aplicado inmutable, sin consultar precios nuevos al cerrar un intento.
 * @param inputPerThousandUsd precio de entrada
 * @param outputPerThousandUsd precio de salida
 * @param source referencia de origen/versionado, sin credenciales
 * @param effectiveFrom vigencia del precio */
public record PriceSnapshot(BigDecimal inputPerThousandUsd, BigDecimal outputPerThousandUsd,
    String source, Instant effectiveFrom) {
  /** Unidad del catálogo de precios. */
  private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
  /** Escala de costo físico del esquema vigente. */
  private static final int COST_SCALE = 8;
  /** Escala de precios compatible con el catálogo. */
  private static final int PRICE_SCALE = 6;
  /** Límite de la referencia de origen. */
  private static final int SOURCE_LENGTH = 128;

  /** Valida que un precio cero sea explícito y no un fallback. */
  public PriceSnapshot {
    Objects.requireNonNull(inputPerThousandUsd, "inputPerThousandUsd");
    Objects.requireNonNull(outputPerThousandUsd, "outputPerThousandUsd");
    Objects.requireNonNull(effectiveFrom, "effectiveFrom");
    effectiveFrom = effectiveFrom.truncatedTo(ChronoUnit.MICROS);
    LogicalOperation.text(source, SOURCE_LENGTH);
    if (inputPerThousandUsd.signum() < 0 || outputPerThousandUsd.signum() < 0
        || inputPerThousandUsd.scale() > PRICE_SCALE || outputPerThousandUsd.scale() > PRICE_SCALE
        || inputPerThousandUsd.compareTo(new BigDecimal("1000000")) >= 0
        || outputPerThousandUsd.compareTo(new BigDecimal("1000000")) >= 0) {
      throw new IllegalArgumentException("Precio inválido");
    }
  }

  /** Calcula solamente cuando hay conteos conocidos.
   * @param usage uso observado
   * @return costo calculado o null si el uso se desconoce */
  public BigDecimal cost(TokenUsage usage) {
    if (usage.quality() == TokenUsage.Quality.UNKNOWN || usage.inputTokens() == null || usage.outputTokens() == null) {
      return null;
    }
    return inputPerThousandUsd.multiply(BigDecimal.valueOf(usage.inputTokens()))
        .add(outputPerThousandUsd.multiply(BigDecimal.valueOf(usage.outputTokens())))
        .divide(THOUSAND, COST_SCALE, RoundingMode.HALF_UP);
  }
}
