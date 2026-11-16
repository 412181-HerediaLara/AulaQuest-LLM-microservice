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
      String promptCheck) {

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

  /** Contenido del archivo: corridas medidas y corridas de referencia. */
  private record Stored(List<RunRecord> runs, List<ReferenceRecord> references) { }

  private final Path file;
  private final List<RunRecord> runs;
  private final List<ReferenceRecord> references;

  private HarnessCheckpoint(Path file, List<RunRecord> runs, List<ReferenceRecord> references) {
    this.file = file;
    this.runs = runs;
    this.references = references;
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
      return new HarnessCheckpoint(file, new ArrayList<>(), new ArrayList<>());
    }
    JsonNode root = JSON.readTree(file.toFile());
    if (root.isArray()) {
      // Formato anterior: solo la lista de corridas.
      RunRecord[] legacy = JSON.treeToValue(root, RunRecord[].class);
      return new HarnessCheckpoint(file, new ArrayList<>(List.of(legacy)), new ArrayList<>());
    }
    Stored stored = JSON.treeToValue(root, Stored.class);
    return new HarnessCheckpoint(file,
        new ArrayList<>(stored.runs() == null ? List.of() : stored.runs()),
        new ArrayList<>(stored.references() == null ? List.of() : stored.references()));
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

  private void save() throws IOException {
    Files.createDirectories(file.getParent());
    Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
    JSON.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), new Stored(runs, references));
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

  /** @return llamadas acumuladas en todo el checkpoint, medidas y de referencia */
  long totalCalls() {
    return runs.stream().mapToLong(RunRecord::calls).sum()
        + references.stream().mapToLong(ReferenceRecord::calls).sum();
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
