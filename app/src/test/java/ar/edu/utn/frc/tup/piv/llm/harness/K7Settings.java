package ar.edu.utn.frc.tup.piv.llm.harness;

import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.FakeBehavior;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Provider;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Parámetros de la prueba de punta a punta del copiloto con el modelo real (K7), leídos de propiedades del sistema.
 *
 * <p>Propiedades: {@code k7.provider} ({@code fake|real}, por defecto {@code fake}), {@code k7.model} (despliegue;
 * por defecto {@value #REAL_MODEL} con el proveedor real), {@code k7.maxCalls} (tope duro de llamadas al proveedor,
 * 400 por defecto), {@code k7.checkpoint}, {@code k7.reportDir}, {@code k7.seed}, {@code k7.journeys} (lista de
 * recorridos separada por coma; por defecto todos) y, solo con el proveedor falso, {@code k7.fake.noise} y
 * {@code k7.fake.rateLimit}.
 *
 * @param provider proveedor de la corrida
 * @param model despliegue que atiende al copiloto, la generación, el ensayo y la calibración
 * @param maxCalls tope duro de llamadas al proveedor, con las del reintento por 429
 * @param checkpoint archivo del checkpoint reanudable
 * @param reportDir carpeta del reporte
 * @param seed semilla del proveedor falso
 * @param fake comportamiento del proveedor falso
 * @param journeys recorridos a correr, en orden
 */
record K7Settings(Provider provider, String model, long maxCalls, Path checkpoint, Path reportDir, long seed,
    FakeBehavior fake, List<String> journeys) {

  /** Modelo de la corrida real. */
  static final String REAL_MODEL = "deepseek-v4.1-flash";
  /** Tope por defecto de llamadas al proveedor real, el que autorizó el usuario. */
  static final long DEFAULT_MAX_CALLS = 400;
  private static final String DEFAULT_DIR = "/home/rcoleman/wt/cop-k7/.harness";

  /**
   * Lee y valida las propiedades.
   *
   * @return configuración de la corrida
   */
  static K7Settings fromSystemProperties() {
    Provider provider = switch (property("k7.provider", "fake").trim().toLowerCase(Locale.ROOT)) {
      case "fake" -> Provider.FAKE;
      case "real" -> Provider.REAL;
      default -> throw new IllegalStateException("k7.provider debe ser fake o real");
    };
    String model = property("k7.model", provider == Provider.REAL ? REAL_MODEL : "k7-fake-model");
    long maxCalls = Long.parseLong(property("k7.maxCalls", Long.toString(DEFAULT_MAX_CALLS)));
    if (maxCalls <= 0) {
      throw new IllegalStateException("-Dk7.maxCalls debe ser mayor que cero");
    }
    return new K7Settings(provider, model, maxCalls,
        Path.of(property("k7.checkpoint", DEFAULT_DIR + "/k7-checkpoint.json")),
        Path.of(property("k7.reportDir", DEFAULT_DIR)),
        Long.parseLong(property("k7.seed", "42")),
        new FakeBehavior(Integer.parseInt(property("k7.fake.noise", "2")),
            Integer.parseInt(property("k7.fake.rateLimit", "3")), 0, 0),
        journeys(property("k7.journeys", String.join(",", K7Scripts.ALL_IDS))));
  }

  /**
   * @param raw lista de recorridos separada por coma
   * @return recorridos en el orden canónico, sin repetidos
   */
  static List<String> journeys(String raw) {
    List<String> wanted = List.of(raw.split(",")).stream().map(String::trim).toList();
    for (String id : wanted) {
      if (!K7Scripts.ALL_IDS.contains(id)) {
        throw new IllegalStateException("k7.journeys: recorrido desconocido " + id + " (válidos: "
            + K7Scripts.ALL_IDS + ")");
      }
    }
    return K7Scripts.ALL_IDS.stream().filter(wanted::contains).toList();
  }

  private static String property(String key, String fallback) {
    return System.getProperty(key, fallback);
  }
}
