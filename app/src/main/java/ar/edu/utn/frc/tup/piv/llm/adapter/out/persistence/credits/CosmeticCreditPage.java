package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;

/** Paginación en memoria del historial cosmético con el mismo cursor que el
 * SQL: binding, watermark de la primera página y ancla que debe seguir
 * existiendo. Orden: instante descendente y, a igual instante, id descendente. */
final class CosmeticCreditPage {
  private CosmeticCreditPage() { }

  /** @param <T> fila del historial
   * @param rows filas ya ordenadas, la más reciente primero
   * @param keys instante e id de cada fila
   * @param request binding, cursor, período y tamaño
   * @param now instante de la lectura
   * @return página y cursor siguiente, o null si no hay más */
  static <T> Page<T> page(List<T> rows, Keys<T> keys, Request request, Instant now) {
    var position = CreditPageCursor.decode(request.cursor(), request.binding(), now);
    var visible = rows.stream().filter(row -> !keys.at().apply(row).isAfter(position.watermark()))
        .filter(row -> within(keys.at().apply(row), request.period())).toList();
    if (position.id() != null) {
      boolean anchored = visible.stream().anyMatch(row -> position.id().equals(keys.id().apply(row))
          && position.at().equals(keys.at().apply(row)));
      if (!anchored) {
        throw CreditPageCursor.invalid();
      }
      visible = visible.stream().filter(row -> before(keys.at().apply(row), keys.id().apply(row), position)).toList();
    }
    boolean more = visible.size() > request.limit();
    var items = more ? List.copyOf(visible.subList(0, request.limit())) : visible;
    String next = more ? CreditPageCursor.encode(request.binding(), new CreditPageCursor.Position(position.watermark(),
        keys.at().apply(items.getLast()), keys.id().apply(items.getLast()))) : null;
    return new Page<>(items, next);
  }

  private static boolean within(Instant at, ConsumptionFilter period) {
    return period == null || !at.isBefore(period.fromInstant()) && at.isBefore(period.toExclusiveInstant());
  }

  private static boolean before(Instant at, String id, CreditPageCursor.Position position) {
    return at.isBefore(position.at()) || at.equals(position.at()) && id.compareTo(position.id()) < 0;
  }

  /** @param <T> fila
   * @param at instante de la fila
   * @param id identidad estable de la fila */
  record Keys<T>(Function<T, Instant> at, Function<T, String> id) { }

  /** @param binding identidad de la consulta
   * @param cursor cursor recibido, o null
   * @param period período opcional
   * @param limit tamaño de página */
  record Request(String binding, String cursor, ConsumptionFilter period, int limit) { }

  /** @param <T> fila
   * @param items filas de la página
   * @param nextCursor cursor siguiente, o null */
  record Page<T>(List<T> items, String nextCursor) { }
}
