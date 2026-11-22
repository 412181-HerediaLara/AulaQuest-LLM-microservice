package ar.edu.utn.frc.tup.piv.llm.harness;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Progreso reanudable de la tanda del arnés (WS-J). Cada corrida terminada se guarda al instante;
 * al reanudar, cada variante sigue desde la última corrida registrada para su clave.
 */
final class HarnessCheckpoint {

  /** Código de falla técnica que deja el gateway cuando agota los reintentos por 429. */
  static final String RATE_LIMIT_CODE = "PROVIDER_RATE_LIMIT";

  private static final ObjectMapper JSON = new ObjectMapper();

  /**
   * Resultado de una corrida.
   *
   * @param key proveedor|modelo|golden|variante, identifica la tanda
   * @param index número de corrida dentro de la clave, desde 1
   * @param category PASSED, FAILED_VERDICT o FAILED_TECHNICAL, según el estado de la corrida
   * @param failureCode código de falla técnica, o nulo si no hubo
   * @param durationMs duración de la corrida en milisegundos
   * @param calls llamadas registradas por el gateway durante la corrida
   * @param tokens tokens de entrada más salida de esas llamadas
   * @param finishReason finish_reason observados, separados por coma
   * @param extract extracto breve de la falla o del veredicto
   * @param noise si el golden set era de ruido puro
   * @param at instante de cierre en ISO-8601
   * @param setName set de golden de la corrida
   * @param promptCheck verificación del prompt (solo con proveedor falso), por ejemplo {@code skills 9/9}
   * @param team cifras del equipo (acuerdo, árbitro, duda, llamadas por miembro, efecto); nulo si la tanda
   *     no mide al equipo o si la corrida es anterior a esta versión del checkpoint
   */
  record RunRecord(
      String key,
      int index,
      String category,
      String failureCode,
      long durationMs,
      long calls,
      long tokens,
      String finishReason,
      String extract,
      boolean noise,
      String at,
      String setName,
      String promptCheck,
      HarnessTeamStats team) {

    /** Corrida sin cifras del equipo: tanda de A solo y checkpoints de antes del equipo. */
    RunRecord(String key, int index, String category, String failureCode, long durationMs, long calls,
        long tokens, String finishReason, String extract, boolean noise, String at, String setName,
        String promptCheck) {
      this(key, index, category, failureCode, durationMs, calls, tokens, finishReason, extract, noise, at,
          setName, promptCheck, null);
    }

    /** @return true si la corrida es un falso negativo por ruido */
    boolean falseNegative() {
      return noise && "FAILED_VERDICT".equals(category);
    }

    /** @return true si la corrida no cuenta en las estadísticas (error del propio arnés) */
    boolean countable() {
      return !"HARNESS_ERROR".equals(category);
    }
  }

  /**
   * Corrida de referencia de un set de ruido. No cuenta en la medición, pero sus llamadas sí cuentan
   * en el tope. Sus notas por caso alimentan la mediana que se usa como referencia.
   *
   * @param key proveedor|modelo|variante|set, identifica la referencia
   * @param index número de corrida de referencia dentro de la clave, desde 1
   * @param calls llamadas registradas durante la corrida
   * @param tokens tokens de entrada más salida
   * @param cases notas del modelo por caso (en orden del set) y dimensión
   * @param at instante de cierre en ISO-8601
   */
  record ReferenceRecord(
      String key, int index, long calls, long tokens, List<Map<String, Integer>> cases, String at) { }

  /**
   * Contenido del archivo: corridas medidas, corridas de referencia y, con {@code golden=generated},
   * los sets generados y su medición.
   */
  private record Stored(List<RunRecord> runs, List<ReferenceRecord> references,
      List<HarnessGenerated.Generated> generated, List<HarnessGenerated.Measured> measured) { }

  private final Path file;
  private final List<RunRecord> runs;
  private final List<ReferenceRecord> references;
  private final List<HarnessGenerated.Generated> generated;
  private final List<HarnessGenerated.Measured> measured;

  private HarnessCheckpoint(Path file, List<RunRecord> runs, List<ReferenceRecord> references,
      List<HarnessGenerated.Generated> generated, List<HarnessGenerated.Measured> measured) {
    this.file = file;
    this.runs = runs;
    this.references = references;
    this.generated = generated;
    this.measured = measured;
  }

  /**
   * Carga el checkpoint o devuelve uno vacío si el archivo no existe.
   *
   * @param file ruta del checkpoint
   * @return checkpoint listo para seguir
   * @throws IOException si el archivo existe y no se puede leer
   */
  static HarnessCheckpoint load(Path file) throws IOException {
    if (!Files.exists(file)) {
      return new HarnessCheckpoint(file, new ArrayList<>(), new ArrayList<>(), new ArrayList<>(),
          new ArrayList<>());
    }
    JsonNode root = JSON.readTree(file.toFile());
    if (root.isArray()) {
      // Formato anterior: solo la lista de corridas.
      RunRecord[] legacy = JSON.treeToValue(root, RunRecord[].class);
      return new HarnessCheckpoint(file, new ArrayList<>(List.of(legacy)), new ArrayList<>(),
          new ArrayList<>(), new ArrayList<>());
    }
    Stored stored = JSON.treeToValue(root, Stored.class);
    return new HarnessCheckpoint(file,
        new ArrayList<>(stored.runs() == null ? List.of() : stored.runs()),
        new ArrayList<>(stored.references() == null ? List.of() : stored.references()),
        new ArrayList<>(stored.generated() == null ? List.of() : stored.generated()),
        new ArrayList<>(stored.measured() == null ? List.of() : stored.measured()));
  }

  /**
   * Agrega una corrida y guarda el archivo de forma atómica (escribe a un temporal y renombra).
   *
   * @param record corrida terminada
   * @throws IOException si no se puede escribir
   */
  void add(RunRecord record) throws IOException {
    runs.add(record);
    save();
  }

  /**
   * Agrega una corrida de referencia y guarda el archivo: al reanudar no se recalcula.
   *
   * @param record corrida de referencia terminada
   * @throws IOException si no se puede escribir
   */
  void addReference(ReferenceRecord record) throws IOException {
    references.add(record);
    save();
  }

  /**
   * Agrega un set generado y guarda el archivo: al reanudar no se vuelve a generar.
   *
   * @param record set generado, con sus casos y las llamadas de generación
   * @throws IOException si no se puede escribir
   */
  void addGenerated(HarnessGenerated.Generated record) throws IOException {
    generated.add(record);
    save();
  }

  /**
   * Agrega la medición de un set generado (medianas del evaluador y veredicto).
   *
   * @param record medición terminada
   * @throws IOException si no se puede escribir
   */
  void addMeasured(HarnessGenerated.Measured record) throws IOException {
    measured.add(record);
    save();
  }

  /**
   * @param key clave de generación
   * @param index número de set generado, desde 1
   * @return el set ya generado, si está en el checkpoint
   */
  java.util.Optional<HarnessGenerated.Generated> generatedFor(String key, int index) {
    return generated.stream().filter(g -> g.key().equals(key) && g.index() == index
        && !g.cases().isEmpty()).findFirst();
  }

  /**
   * @param key clave de medición (con variante)
   * @param index número de set generado
   * @return true si ese set ya se midió bajo esa clave
   */
  boolean isMeasured(String key, int index) {
    return measured.stream().anyMatch(m -> m.key().equals(key) && m.index() == index);
  }

  /** @return todos los sets generados */
  List<HarnessGenerated.Generated> generated() {
    return List.copyOf(generated);
  }

  /** @return todas las mediciones de sets generados */
  List<HarnessGenerated.Measured> measured() {
    return List.copyOf(measured);
  }

  private void save() throws IOException {
    Files.createDirectories(file.getParent());
    Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
    JSON.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), new Stored(runs, references, generated, measured));
    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
  }

  /**
   * @param key clave de referencia
   * @return corridas de referencia ya registradas para esa clave
   */
  List<ReferenceRecord> referencesFor(String key) {
    return references.stream().filter(r -> r.key().equals(key)).toList();
  }

  /** @return todas las corridas de referencia registradas */
  List<ReferenceRecord> references() {
    return List.copyOf(references);
  }

  /**
   * @param key clave de tanda
   * @return corridas ya registradas para esa clave
   */
  int countFor(String key) {
    return (int) runs.stream().filter(r -> r.key().equals(key)).count();
  }

  /** @return todas las corridas registradas */
  List<RunRecord> runs() {
    return List.copyOf(runs);
  }

  /** @return llamadas acumuladas en todo el checkpoint: medidas, de referencia y de generación */
  long totalCalls() {
    return runs.stream().mapToLong(RunRecord::calls).sum()
        + references.stream().mapToLong(ReferenceRecord::calls).sum()
        + generationCalls();
  }

  /** @return llamadas de generación (propuesta asistida y ensayo), aparte de las de calibración */
  long generationCalls() {
    return generated.stream().mapToLong(HarnessGenerated.Generated::calls).sum();
  }

  /**
   * Cuántas corridas seguidas, contando desde la última, terminaron con 429 agotado.
   *
   * @return racha de cortes por 429; cero si la última corrida no fue 429
   */
  int trailingRateLimits() {
    int streak = 0;
    for (int i = runs.size() - 1; i >= 0; i--) {
      if (!RATE_LIMIT_CODE.equals(runs.get(i).failureCode())) {
        break;
      }
      streak++;
    }
    return streak;
  }
}
