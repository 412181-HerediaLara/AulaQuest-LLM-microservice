package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Deriva del evaluador medida con las correcciones del docente (V3).
 * Cada corrección da la distancia absoluta entre la nota de la IA y la del
 * docente, en la final y por dimensión; mantener la nota (UPHELD) vale cero.
 * Se promedia la ventana de las últimas correcciones de una corrida. */
public final class CalibrationDrift {
  /** Decimales con que se informan los promedios. */
  private static final int SCALE = 2;

  private CalibrationDrift() { }

  /** Una corrección del docente medida contra la nota de la IA.
   * @param finalDistance distancia absoluta de la nota final, en puntos 0-100
   * @param dimensionDistances distancia absoluta por dimensión, en puntos 0-100 */
  public record Sample(int finalDistance, Map<String, Integer> dimensionDistances) {
    /** Copia las distancias y rechaza valores negativos. */
    public Sample {
      if (finalDistance < 0) {
        throw new IllegalArgumentException("finalDistance no puede ser negativa");
      }
      dimensionDistances = Map.copyOf(dimensionDistances);
      if (dimensionDistances.values().stream().anyMatch(distance -> distance < 0)) {
        throw new IllegalArgumentException("Las distancias por dimensión no pueden ser negativas");
      }
    }

    /** El docente mantuvo la nota: distancia cero en todo.
     * @param dimensionKeys dimensiones de la evaluación
     * @return la muestra sin distancia */
    public static Sample upheld(Iterable<String> dimensionKeys) {
      Map<String, Integer> zero = new LinkedHashMap<>();
      dimensionKeys.forEach(key -> zero.put(key, 0));
      return new Sample(0, zero);
    }

    /** El docente cambió la nota: distancia contra la original de la IA.
     * @param aiFinal nota final de la IA
     * @param aiDimensions notas por dimensión de la IA
     * @param teacherFinal nota final del docente
     * @param teacherDimensions notas por dimensión del docente
     * @return la muestra; una dimensión que falta en el docente vale cero */
    public static Sample corrected(int aiFinal, Map<String, Integer> aiDimensions, int teacherFinal,
        Map<String, Integer> teacherDimensions) {
      Map<String, Integer> distances = new LinkedHashMap<>();
      aiDimensions.forEach((key, score) ->
          distances.put(key, Math.abs(teacherDimensions.getOrDefault(key, score) - score)));
      return new Sample(Math.abs(teacherFinal - aiFinal), distances);
    }
  }

  /** Umbrales de la deriva.
   * @param windowSize cantidad de correcciones de la ventana móvil
   * @param minSamples mínimo de correcciones para concluir
   * @param maxMeanError distancia media máxima de la nota final
   * @param maxDimensionMeanError distancia media máxima por dimensión */
  public record Thresholds(int windowSize, int minSamples, BigDecimal maxMeanError,
      BigDecimal maxDimensionMeanError) {
    /** Valida que la ventana alcance para el mínimo y los umbrales. */
    public Thresholds {
      if (minSamples < 1 || windowSize < minSamples) {
        throw new IllegalArgumentException("La ventana debe ser al menos el mínimo de muestras (>= 1)");
      }
      if (maxMeanError.signum() < 0 || maxDimensionMeanError.signum() < 0) {
        throw new IllegalArgumentException("Los umbrales no pueden ser negativos");
      }
    }
  }

  /** @param sampleCount correcciones medidas
   * @param meanFinalDistance media de la nota final
   * @param meanDimensionDistances media por dimensión
   * @param enoughSamples si hay el mínimo de muestras
   * @param exceededDimensions dimensiones sobre su umbral
   * @param finalExceeded si la nota final pasa su umbral */
  public record Assessment(int sampleCount, BigDecimal meanFinalDistance,
      Map<String, BigDecimal> meanDimensionDistances, boolean enoughSamples,
      List<String> exceededDimensions, boolean finalExceeded) {
    /** @return si hay muestras suficientes y algún umbral está superado */
    public boolean drifting() {
      return enoughSamples && (finalExceeded || !exceededDimensions.isEmpty());
    }
  }

  /** Mide la distancia media de la nota final y de cada dimensión.
   * @param window correcciones, la más reciente primero
   * @param thresholds umbrales de la deriva
   * @return la medición; con menos del mínimo no concluye deriva */
  public static Assessment assess(List<Sample> window, Thresholds thresholds) {
    List<Sample> samples = window.size() > thresholds.windowSize()
        ? window.subList(0, thresholds.windowSize()) : window;
    int count = samples.size();
    if (count == 0) {
      return new Assessment(0, BigDecimal.ZERO.setScale(SCALE), Map.of(), false, List.of(), false);
    }
    BigDecimal meanFinal = mean(samples.stream().mapToLong(Sample::finalDistance).sum(), count);
    Map<String, long[]> perDimension = new TreeMap<>();
    samples.forEach(sample -> accumulate(perDimension, sample));
    Map<String, BigDecimal> means = new LinkedHashMap<>();
    List<String> exceeded = new ArrayList<>();
    perDimension.forEach((key, acc) -> {
      BigDecimal value = mean(acc[0], (int) acc[1]);
      means.put(key, value);
      if (value.compareTo(thresholds.maxDimensionMeanError()) > 0) {
        exceeded.add(key);
      }
    });
    return new Assessment(count, meanFinal, means, count >= thresholds.minSamples(),
        List.copyOf(exceeded), meanFinal.compareTo(thresholds.maxMeanError()) > 0);
  }

  private static void accumulate(Map<String, long[]> perDimension, Sample sample) {
    sample.dimensionDistances().forEach((key, distance) -> {
      long[] acc = perDimension.computeIfAbsent(key, ignored -> new long[2]);
      acc[0] += distance;
      acc[1]++;
    });
  }

  private static BigDecimal mean(long total, int count) {
    return BigDecimal.valueOf(total).divide(BigDecimal.valueOf(count), SCALE, RoundingMode.HALF_UP);
  }
}
