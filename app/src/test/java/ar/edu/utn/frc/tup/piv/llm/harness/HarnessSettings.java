package ar.edu.utn.frc.tup.piv.llm.harness;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Parámetros de una tanda del arnés de WS-J, leídos de propiedades del sistema.
 *
 * <p>Propiedades: {@code harness.model}, {@code harness.variant} ({@code all} o lista separada por
 * {@code ;} de {@code anclas=si|no,skills=si|no}), {@code harness.runs} (corridas por variante hasta
 * completar en esta tanda), {@code harness.maxCalls}, {@code harness.provider} ({@code fake|real}),
 * {@code harness.golden} ({@code noise|teacher}), {@code harness.checkpoint}, {@code harness.priors},
 * {@code harness.reportDir} y {@code harness.seed}.
 */
record HarnessSettings(
    String model,
    List<Variant> variants,
    int runs,
    long maxCalls,
    Provider provider,
    GoldenKind golden,
    Path checkpoint,
    Path priors,
    Path reportDir,
    long seed,
    FakeBehavior fake) {

  /** Proveedor usado por la tanda. */
  enum Provider { FAKE, REAL }

  /**
   * Comportamiento del proveedor falso, en porcentaje de pedidos. Con los valores por defecto es un
   * proveedor razonable; subirlos fuerza fallas para probar el conteo y el corte por 429.
   *
   * @param noise ruido máximo por dimensión (±noise)
   * @param rateLimitPercent pedidos que responden 429
   * @param emptyPercent pedidos con contenido vacío
   * @param lengthPercent pedidos con finish_reason length
   */
  record FakeBehavior(int noise, int rateLimitPercent, int emptyPercent, int lengthPercent) { }

  /** Tipo de golden set: ruido puro (falso negativo) o docente (acuerdo con el docente). */
  enum GoldenKind { NOISE, TEACHER }

  /** Variante de configuración. Las anclas y las skills se etiquetan; ver la nota en el runbook. */
  record Variant(boolean anchors, boolean skills) {

    /** @return etiqueta legible, por ejemplo {@code anclas=si | skills=no} */
    String label() {
      return "anclas=" + si(anchors) + " · skills=" + si(skills);
    }

    private static String si(boolean value) {
      return value ? "si" : "no";
    }
  }

  private static final String DEFAULT_CHECKPOINT = "/home/rcoleman/wt/ws-j/.harness/checkpoint.json";
  private static final String DEFAULT_PRIORS = "/home/rcoleman/wt/ws-j/.harness/priors.json";
  private static final String DEFAULT_FAKE_REPORT_DIR = "/home/rcoleman/wt/ws-j/.harness";
  private static final String REAL_REPORT_DIR = "/home/rcoleman/Compartido-Mac/analisis-calibracion";

  /**
   * Lee y valida las propiedades. Falla con un mensaje claro si algún valor no se entiende.
   *
   * @return configuración de la tanda
   */
  static HarnessSettings fromSystemProperties() {
    Provider provider = parseProvider(property("harness.provider", "fake"));
    GoldenKind golden = parseGolden(property("harness.golden", "noise"));
    String model = property("harness.model", provider == Provider.FAKE ? "harness-fake-evaluator" : "");
    if (model.isBlank()) {
      throw new IllegalStateException("Falta -Dharness.model (modelo o despliegue a medir)");
    }
    int runs = positiveInt("harness.runs", 3);
    long maxCalls = positiveInt("harness.maxCalls", 9000);
    Path reportDir = Path.of(property("harness.reportDir",
        provider == Provider.FAKE ? DEFAULT_FAKE_REPORT_DIR : REAL_REPORT_DIR));
    return new HarnessSettings(
        model,
        parseVariants(property("harness.variant", "all")),
        runs,
        maxCalls,
        provider,
        golden,
        Path.of(property("harness.checkpoint", DEFAULT_CHECKPOINT)),
        Path.of(property("harness.priors", DEFAULT_PRIORS)),
        reportDir,
        Long.parseLong(property("harness.seed", "42")),
        new FakeBehavior(
            nonNegativeInt("harness.fake.noise", 3),
            nonNegativeInt("harness.fake.rateLimit", 5),
            nonNegativeInt("harness.fake.empty", 3),
            nonNegativeInt("harness.fake.length", 3)));
  }

  /**
   * Interpreta la variante. {@code all} devuelve las cuatro combinaciones de anclas y skills.
   *
   * @param raw texto de {@code harness.variant}
   * @return variantes en orden estable
   */
  static List<Variant> parseVariants(String raw) {
    if ("all".equalsIgnoreCase(raw.trim())) {
      List<Variant> all = new ArrayList<>();
      for (boolean anchors : new boolean[] {true, false}) {
        for (boolean skills : new boolean[] {true, false}) {
          all.add(new Variant(anchors, skills));
        }
      }
      return all;
    }
    List<Variant> variants = new ArrayList<>();
    for (String part : raw.split(";")) {
      boolean anchors = false;
      boolean skills = false;
      for (String pair : part.trim().split(",")) {
        String[] kv = pair.trim().split("=");
        if (kv.length != 2) {
          throw new IllegalStateException("harness.variant mal formada: " + part);
        }
        boolean value = switch (kv[1].trim().toLowerCase(java.util.Locale.ROOT)) {
          case "si", "sí", "yes" -> true;
          case "no" -> false;
          default -> throw new IllegalStateException("harness.variant: valor no válido en " + part);
        };
        switch (kv[0].trim().toLowerCase(java.util.Locale.ROOT)) {
          case "anclas" -> anchors = value;
          case "skills" -> skills = value;
          default -> throw new IllegalStateException("harness.variant: clave desconocida en " + part);
        }
      }
      variants.add(new Variant(anchors, skills));
    }
    return variants;
  }

  private static Provider parseProvider(String raw) {
    return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
      case "fake" -> Provider.FAKE;
      case "real" -> Provider.REAL;
      default -> throw new IllegalStateException("harness.provider debe ser fake o real");
    };
  }

  private static GoldenKind parseGolden(String raw) {
    return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
      case "noise" -> GoldenKind.NOISE;
      case "teacher" -> GoldenKind.TEACHER;
      default -> throw new IllegalStateException("harness.golden debe ser noise o teacher");
    };
  }

  private static int positiveInt(String key, int fallback) {
    int value = Integer.parseInt(property(key, Integer.toString(fallback)));
    if (value <= 0) {
      throw new IllegalStateException("-D" + key + " debe ser mayor que cero");
    }
    return value;
  }

  private static int nonNegativeInt(String key, int fallback) {
    int value = Integer.parseInt(property(key, Integer.toString(fallback)));
    if (value < 0) {
      throw new IllegalStateException("-D" + key + " no puede ser negativo");
    }
    return value;
  }

  private static String property(String key, String fallback) {
    return System.getProperty(key, fallback);
  }
}
