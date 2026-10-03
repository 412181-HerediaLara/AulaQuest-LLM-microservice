package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/** Reparto de enteros por el método del mayor resto, sin azar. */
public final class Apportionment {

  private Apportionment() { }

  /** Reparte el total en proporción a los pesos; la suma es exacta y los
   * restos se desempatan por el orden de los pesos.
   * @param <K> clave del reparto
   * @param total cantidad a repartir
   * @param weights pesos no negativos, en orden de desempate
   * @return cantidad asignada por clave, en el mismo orden */
  public static <K> Map<K, Integer> largestRemainder(
      int total, Map<K, Long> weights) {
    List<K> keys = new ArrayList<>(weights.keySet());
    long sum = weights.values().stream().mapToLong(Long::longValue).sum();
    int[] base = new int[keys.size()];
    long[] remainder = new long[keys.size()];
    if (sum > 0) {
      for (int i = 0; i < keys.size(); i++) {
        long numerator = total * weights.get(keys.get(i));
        base[i] = (int) (numerator / sum);
        remainder[i] = numerator % sum;
      }
    }
    int left = sum > 0 ? total - IntStream.of(base).sum() : 0;
    List<Integer> byRemainder =
        new ArrayList<>(IntStream.range(0, keys.size()).boxed().toList());
    byRemainder.sort(Comparator.comparingLong((Integer i) -> remainder[i]).reversed());
    byRemainder.stream().limit(left).forEach(i -> base[i]++);
    Map<K, Integer> result = new LinkedHashMap<>();
    for (int i = 0; i < keys.size(); i++) {
      result.put(keys.get(i), base[i]);
    }
    return result;
  }

  /** Reparto proporcional con tope por clave; el excedente pasa a las demás.
   * @param <K> clave del reparto
   * @param total cantidad a repartir
   * @param weights pesos; con peso cero no recibe nada
   * @param caps tope de cada clave
   * @return cantidad asignada por clave */
  public static <K> Map<K, Integer> largestRemainderCapped(
      int total, Map<K, Long> weights, Map<K, Integer> caps) {
    Map<K, Integer> result = new LinkedHashMap<>();
    Map<K, Long> open = new LinkedHashMap<>();
    weights.forEach(
        (key, weight) -> {
          result.put(key, 0);
          if (weight > 0 && caps.get(key) > 0) {
            open.put(key, weight);
          }
        });
    int remaining = total;
    while (remaining > 0 && !open.isEmpty()) {
      Map<K, Integer> share = largestRemainder(remaining, open);
      List<K> saturated =
          share.entrySet().stream()
              .filter(entry -> entry.getValue() > caps.get(entry.getKey()))
              .map(Map.Entry::getKey)
              .toList();
      if (saturated.isEmpty()) {
        result.putAll(share);
        remaining = 0;
      } else {
        for (K key : saturated) {
          result.put(key, caps.get(key));
          remaining -= caps.get(key);
          open.remove(key);
        }
      }
    }
    return result;
  }

  /**
   * Intercala grupos por posición relativa: el elemento j de un grupo de
   * tamaño s queda en (j + 0,5) / s. Cualquier tramo de la secuencia tiene
   * una mezcla de grupos parecida a la total.
   *
   * @param sizes tamaño de cada grupo
   * @return para cada posición, el índice de su grupo
   */
  public static int[] interleave(int... sizes) {
    return IntStream.range(0, sizes.length)
        .boxed()
        .flatMap(
            group ->
                IntStream.range(0, sizes[group])
                    .mapToObj(j -> new Point((2 * j + 1) / (2.0 * sizes[group]), group)))
        .sorted(Comparator.comparingDouble(Point::position).thenComparingInt(Point::group))
        .mapToInt(Point::group)
        .toArray();
  }

  /**
   * Posición relativa de un elemento dentro de su grupo.
   *
   * @param position posición relativa en (0, 1)
   * @param group índice del grupo
   */
  private record Point(double position, int group) { }
}
