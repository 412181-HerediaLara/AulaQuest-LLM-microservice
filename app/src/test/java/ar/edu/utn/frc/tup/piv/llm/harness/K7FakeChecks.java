package ar.edu.utn.frc.tup.piv.llm.harness;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Comprobaciones de la corrida con el proveedor FALSO: los cuatro recorridos completos con lo que el copiloto falso
 * hace a propósito (una edición manual, un reintento por respuesta inválida, el pedido directo de casos), el
 * conteo de llamadas dentro de lo reservado y el tope. Fallan con {@link AssertionError} y un mensaje claro.
 */
final class K7FakeChecks {

  private K7FakeChecks() {
  }

  /**
   * @param settings parámetros de la corrida
   * @param results resultados, en el orden de los recorridos
   * @param stop motivo del corte, o nulo si no hubo
   */
  static void verify(K7Settings settings, List<K7Result> results, String stop) {
    long total = results.stream().mapToLong(K7Result::totalCalls).sum();
    require(total <= settings.maxCalls(), "gastó " + total + " llamadas con un tope de " + settings.maxCalls());
    for (K7Result result : results) {
      require(result.totalCalls() <= result.reserved() || result.reserved() == 0,
          result.id() + ": gastó " + result.totalCalls() + " con " + result.reserved() + " reservadas");
    }
    if (stop != null) {
      require(results.stream().anyMatch(r -> K7Result.NOT_RUN.equals(r.status())),
          "con un corte por tope tiene que haber un recorrido que no empezó");
      return;
    }
    require(System.getProperty("k7.fake.bias") != null || allCompleted(results), "los recorridos no completaron: "
        + results.stream().map(r -> r.id() + "=" + r.status() + (r.reason().isEmpty() ? "" : " (" + r.reason() + ")"))
        .collect(Collectors.joining(", ")));
    if (System.getProperty("k7.fake.bias") != null) {
      return;
    }
    Map<String, K7Result> byId = results.stream().collect(Collectors.toMap(K7Result::id, r -> r));
    for (K7Result result : results) {
      require("PASSED".equals(result.runState()) && result.activated(),
          result.id() + ": la calibración tenía que pasar y quedar activa: " + result.runState());
      require(result.cases().size() == 4, result.id() + ": se pidieron 4 casos y hay " + result.cases().size());
    }
    require(byId.get(K7Scripts.RECURSION).manualEdits().isEmpty(), "recursion no debía necesitar edición manual");
    require(byId.get(K7Scripts.NORMALIZATION).manualEdits().stream().anyMatch(e -> e.startsWith("FOCUS")),
        "normalizacion tenía que usar la edición manual en FOCUS");
    require(byId.get(K7Scripts.OOP).invalidPatchTurns() >= 1, "poo tenía que registrar turnos con parche inválido");
    K7Result challenge = byId.get(K7Scripts.CHALLENGE);
    require(challenge.manualEdits().stream().anyMatch(e -> e.startsWith("CASES")),
        "el desafío tenía que generar los casos con el botón");
    challenge.checks().forEach((name, value) -> require(!value.startsWith("FALLA"), name + ": " + value));
    require(challenge.checks().keySet().stream().anyMatch(name -> name.startsWith("Curso intacto")),
        "faltó verificar que el curso quedó igual");
  }

  private static boolean allCompleted(List<K7Result> results) {
    return results.stream().allMatch(r -> K7Result.COMPLETED.equals(r.status()));
  }

  private static void require(boolean condition, String message) {
    if (!condition) {
      throw new AssertionError("K7 con proveedor falso: " + message);
    }
  }
}
