package ar.edu.utn.frc.tup.piv.llm.harness;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetMode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Parámetros de una tanda del arnés de WS-J, leídos de propiedades del sistema.
 *
 * <p>Propiedades: {@code harness.model}, {@code harness.variant} ({@code all} o lista separada por
 * {@code ;} de {@code skills=si|no}; las anclas son obligatorias y no son una variante), {@code harness.runs} (corridas por variante hasta
 * completar en esta tanda), {@code harness.maxCalls}, {@code harness.provider} ({@code fake|real}),
 * {@code harness.golden} ({@code noise|teacher|generated}), {@code harness.checkpoint}, {@code harness.sets} (lista de sets
 * separada por {@code ,}; por defecto los cuatro), {@code harness.referenceRuns} (K corridas de
 * referencia del set de ruido, 3 por defecto), {@code harness.generatedSets} (sets a generar con
 * {@code golden=generated}, 6 por defecto), {@code harness.proposalTimeoutMinutes} (espera de cada propuesta
 * hasta su estado terminal, con sus reintentos internos; 40 por defecto), {@code harness.reportDir} y {@code harness.seed}.
 *
 * <p>Con {@code golden=generated}, el generador de casos se configura con
 * {@code -Dllm.golden-set-proposal.rehearsal-repetitions=N} y {@code -Dllm.golden-set-proposal.target-mode=EXACT|LEVELS},
 * o dentro de {@code harness.variant} con {@code rehearsal=N} y {@code targets=exact|levels}
 * (por ejemplo {@code skills=no,rehearsal=3,targets=levels}); ver {@link GeneratorOptions}.
 */
record HarnessSettings(
    String model,
    List<Variant> variants,
    int runs,
    long maxCalls,
    Provider provider,
    GoldenKind golden,
    Path checkpoint,
    List<String> sets,
    int referenceRuns,
    Path reportDir,
    long seed,
    FakeBehavior fake,
    int generatedSets,
    int proposalTimeoutMinutes,
    GeneratorOptions generator) {

  /**
   * Cómo genera los casos la propuesta asistida durante la tanda: son propiedades del servicio
   * ({@code llm.golden-set-proposal.*}) que no cambian dentro de una corrida del arnés. Forman parte de
   * la clave del checkpoint cuando no son las de por defecto, para no mezclar mediciones.
   *
   * @param rehearsalRepetitions ensayos en paralelo por caso generado, de 1 a 5
   * @param targetMode EXACT (plantilla v5) o LEVELS (plantilla v6)
   */
  record GeneratorOptions(int rehearsalRepetitions, TargetMode targetMode) {

    /** Propiedad del servicio: ensayos por caso. */
    static final String REHEARSAL_PROPERTY = "llm.golden-set-proposal.rehearsal-repetitions";
    /** Propiedad del servicio: modo del objetivo. */
    static final String MODE_PROPERTY = "llm.golden-set-proposal.target-mode";
    /** Mínimo de ensayos por caso. */
    private static final int MIN_REHEARSALS = 1;
    /** Ensayos por caso por defecto del servicio. */
    private static final int DEFAULT_REHEARSALS = 3;
    /** Máximo de ensayos por caso. */
    private static final int MAX_REHEARSALS = 5;

    /** Valida el rango de los ensayos. */
    GeneratorOptions {
      if (rehearsalRepetitions < MIN_REHEARSALS || rehearsalRepetitions > MAX_REHEARSALS) {
        throw new IllegalStateException("rehearsal-repetitions debe estar entre 1 y 5");
      }
    }

    /** @return las de por defecto del servicio: tres ensayos por caso y objetivo por nivel */
    static GeneratorOptions defaults() {
      return new GeneratorOptions(DEFAULT_REHEARSALS, TargetMode.LEVELS);
    }

    /** @return true si son las de por defecto */
    boolean isDefault() {
      return rehearsalRepetitions == DEFAULT_REHEARSALS && targetMode == TargetMode.LEVELS;
    }

    /** @return sufijo de las claves del checkpoint; vacío con las de por defecto */
    String tag() {
      return isDefault() ? "" : "#rehearsal" + rehearsalRepetitions + "-" + targetMode;
    }

    /** @return texto para el reporte */
    String label() {
      return "rehearsal-repetitions=" + rehearsalRepetitions + ", target-mode=" + targetMode;
    }

    /**
     * Las opciones salen de {@code harness.variant} (claves {@code rehearsal} y {@code targets}) y, si
     * no están, de las propiedades {@code llm.golden-set-proposal.*} pasadas por {@code -D}.
     *
     * @param rawVariant texto de {@code harness.variant}
     * @return las opciones de la tanda
     */
    static GeneratorOptions fromSystemProperties(String rawVariant) {
      GeneratorOptions fromVariant = parse(rawVariant);
      int rehearsal = fromVariant.rehearsalRepetitions;
      TargetMode mode = fromVariant.targetMode;
      String rehearsalProperty = System.getProperty(REHEARSAL_PROPERTY);
      String modeProperty = System.getProperty(MODE_PROPERTY);
      if (rehearsalProperty != null && !hasKey(rawVariant, "rehearsal")) {
        rehearsal = Integer.parseInt(rehearsalProperty.trim());
      }
      if (modeProperty != null && !hasKey(rawVariant, "targets")) {
        mode = mode(modeProperty);
      }
      return new GeneratorOptions(rehearsal, mode);
    }

    /**
     * @param rawVariant texto de {@code harness.variant}
     * @return las opciones que escribe la variante; las de por defecto si no escribe ninguna
     */
    static GeneratorOptions parse(String rawVariant) {
      Integer rehearsal = null;
      TargetMode mode = null;
      if (!"all".equalsIgnoreCase(rawVariant.trim())) {
        for (String part : rawVariant.split(";")) {
          for (String pair : part.trim().split(",")) {
            String[] kv = pair.trim().split("=");
            if (kv.length != 2) {
              continue;
            }
            String key = kv[0].trim().toLowerCase(java.util.Locale.ROOT);
            if ("rehearsal".equals(key)) {
              int value = Integer.parseInt(kv[1].trim());
              if (rehearsal != null && rehearsal != value) {
                throw new IllegalStateException("harness.variant: rehearsal distinto entre variantes; es del servicio y vale para toda la tanda");
              }
              rehearsal = value;
            } else if ("targets".equals(key)) {
              TargetMode value = mode(kv[1]);
              if (mode != null && mode != value) {
                throw new IllegalStateException("harness.variant: targets distinto entre variantes; es del servicio y vale para toda la tanda");
              }
              mode = value;
            }
          }
        }
      }
      return new GeneratorOptions(rehearsal == null ? DEFAULT_REHEARSALS : rehearsal,
          mode == null ? TargetMode.LEVELS : mode);
    }

    private static boolean hasKey(String rawVariant, String key) {
      return java.util.Arrays.stream(rawVariant.split("[;,]"))
          .anyMatch(pair -> pair.trim().toLowerCase(java.util.Locale.ROOT).startsWith(key + "="));
    }

    private static TargetMode mode(String raw) {
      return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
        case "exact" -> TargetMode.EXACT;
        case "levels" -> TargetMode.LEVELS;
        default -> throw new IllegalStateException("target-mode debe ser EXACT o LEVELS: " + raw);
      };
    }
  }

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

  /**
   * Tipo de golden set: ruido puro (falso negativo), docente (acuerdo con el docente) o generado
   * (casos que arma la propuesta asistida por puntaje objetivo; la referencia es el objetivo).
   */
  enum GoldenKind { NOISE, TEACHER, GENERATED }

  /**
   * Variante de configuración: con skills la calibración corre con una skill adjunta al borrador;
   * sin skills, sin ninguna. Las anclas (tres niveles por dimensión) son obligatorias en todos los
   * golden sets, así que no son una variante.
   */
  record Variant(boolean skills) {

    /** @return etiqueta legible, por ejemplo {@code skills=no} */
    String label() {
      return "skills=" + si(skills);
    }

    private static String si(boolean value) {
      return value ? "si" : "no";
    }
  }

  /** Sets a generar por defecto con {@code golden=generated}. */
  static final int DEFAULT_GENERATED_SETS = 6;
  /** Minutos que se espera una propuesta: cubre el lease del trabajo y sus reintentos internos. */
  static final int DEFAULT_PROPOSAL_TIMEOUT_MINUTES = 40;
  private static final String DEFAULT_CHECKPOINT = "/home/rcoleman/wt/ws-j/.harness/checkpoint.json";
  /** Sets de golden disponibles (recursos {@code harness/set-<nombre>.json}). */
  static final List<String> ALL_SETS = List.of("course-recursion", "course-normalizacion",
      "challenge-busqueda-binaria", "challenge-pila");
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
    String rawVariant = property("harness.variant", "all");
    Path reportDir = Path.of(property("harness.reportDir",
        provider == Provider.FAKE ? DEFAULT_FAKE_REPORT_DIR : REAL_REPORT_DIR));
    return new HarnessSettings(
        model,
        parseVariants(rawVariant),
        runs,
        maxCalls,
        provider,
        golden,
        Path.of(property("harness.checkpoint", DEFAULT_CHECKPOINT)),
        parseSets(property("harness.sets", String.join(",", ALL_SETS))),
        positiveInt("harness.referenceRuns", 3),
        reportDir,
        Long.parseLong(property("harness.seed", "42")),
        new FakeBehavior(
            nonNegativeInt("harness.fake.noise", 3),
            nonNegativeInt("harness.fake.rateLimit", 5),
            nonNegativeInt("harness.fake.empty", 3),
            nonNegativeInt("harness.fake.length", 3)),
        positiveInt("harness.generatedSets", DEFAULT_GENERATED_SETS),
        positiveInt("harness.proposalTimeoutMinutes", DEFAULT_PROPOSAL_TIMEOUT_MINUTES),
        GeneratorOptions.fromSystemProperties(rawVariant));
  }

  /**
   * Interpreta la variante. {@code all} devuelve con skills y sin skills. Una variante explícita es
   * {@code skills=si|no}; se tolera {@code anclas=si} y se rechaza {@code anclas=no}.
   *
   * @param raw texto de {@code harness.variant}
   * @return variantes en orden estable
   */
  static List<Variant> parseVariants(String raw) {
    if ("all".equalsIgnoreCase(raw.trim())) {
      return List.of(new Variant(true), new Variant(false));
    }
    List<Variant> variants = new ArrayList<>();
    for (String part : raw.split(";")) {
      Boolean skills = null;
      for (String pair : part.trim().split(",")) {
        String[] kv = pair.trim().split("=");
        if (kv.length != 2) {
          throw new IllegalStateException("harness.variant mal formada: " + part);
        }
        String key = kv[0].trim().toLowerCase(java.util.Locale.ROOT);
        switch (key) {
          case "anclas" -> {
            if (!yesNo(kv[1], part)) {
              throw new IllegalStateException(
                  "harness.variant: las anclas son obligatorias, no hay variante anclas=no");
            }
          }
          case "skills" -> skills = yesNo(kv[1], part);
          // Opciones del generador de casos: ver GeneratorOptions; valen para toda la tanda.
          case "rehearsal", "targets" -> { }
          default -> throw new IllegalStateException("harness.variant: clave desconocida en " + part);
        }
      }
      if (skills == null) {
        throw new IllegalStateException("harness.variant: falta skills=si|no en " + part);
      }
      variants.add(new Variant(skills));
    }
    return variants;
  }

  private static boolean yesNo(String raw, String part) {
    return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
      case "si", "sí", "yes" -> true;
      case "no" -> false;
      default -> throw new IllegalStateException("harness.variant: valor no válido en " + part);
    };
  }

  /**
   * @param raw lista de sets separada por coma
   * @return nombres de sets válidos
   */
  static List<String> parseSets(String raw) {
    List<String> sets = new ArrayList<>();
    for (String name : raw.split(",")) {
      String clean = name.trim();
      if (!ALL_SETS.contains(clean)) {
        throw new IllegalStateException("harness.sets: set desconocido " + clean + " (válidos: " + ALL_SETS + ")");
      }
      sets.add(clean);
    }
    return sets;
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
      case "generated" -> GoldenKind.GENERATED;
      default -> throw new IllegalStateException("harness.golden debe ser noise, teacher o generated");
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
