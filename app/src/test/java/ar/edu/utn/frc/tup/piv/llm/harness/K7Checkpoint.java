package ar.edu.utn.frc.tup.piv.llm.harness;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Checkpoint reanudable de K7: las llamadas ya gastadas (el tope es de toda la vida del checkpoint) y los
 * recorridos terminados. Reanudar es volver a lanzar con el mismo archivo: los recorridos terminados no se repiten
 * y el contador del proxy arranca desde lo gastado. Vive en {@code ~/wt/cop-k7/.harness}, nunca en {@code /tmp}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
final class K7Checkpoint {

  private static final ObjectMapper MAPPER = new ObjectMapper()
      .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

  private final Path path;
  private long spent;
  private final Map<String, K7Result> journeys = new LinkedHashMap<>();

  private K7Checkpoint(Path pathParam) {
    this.path = pathParam;
  }

  /** Forma del archivo. */
  private record Stored(long spent, Map<String, K7Result> journeys) { }

  /**
   * @param file archivo del checkpoint; si no existe arranca vacío
   * @return el checkpoint
   */
  static K7Checkpoint load(Path file) {
    K7Checkpoint checkpoint = new K7Checkpoint(file);
    if (Files.exists(file)) {
      try {
        Stored stored = MAPPER.readValue(file.toFile(), Stored.class);
        checkpoint.spent = stored.spent();
        checkpoint.journeys.putAll(stored.journeys() == null ? Map.of() : stored.journeys());
      } catch (IOException e) {
        throw new UncheckedIOException("Checkpoint ilegible: " + file, e);
      }
    }
    return checkpoint;
  }

  /** @return llamadas al proveedor gastadas desde que existe el checkpoint */
  long spent() {
    return spent;
  }

  /**
   * Fija lo gastado y lo guarda: se llama al terminar cada etapa, así un corte no pierde el gasto.
   *
   * @param value llamadas gastadas hasta ahora
   */
  void spent(long value) {
    this.spent = value;
    save();
  }

  /**
   * @param id recorrido
   * @return su resultado final, o nulo si no terminó
   */
  K7Result finished(String id) {
    K7Result result = journeys.get(id);
    return result != null && result.isFinal() ? result : null;
  }

  /**
   * Guarda el resultado de un recorrido terminado.
   *
   * @param result resultado
   */
  void finish(K7Result result) {
    journeys.put(result.id(), result);
    save();
  }

  /** @return los resultados guardados, en el orden en que terminaron */
  Map<String, K7Result> journeys() {
    return new LinkedHashMap<>(journeys);
  }

  private void save() {
    try {
      Files.createDirectories(path.toAbsolutePath().getParent());
      Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
      MAPPER.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), new Stored(spent, journeys));
      Files.move(tmp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException e) {
      throw new UncheckedIOException("No se pudo guardar el checkpoint " + path, e);
    }
  }
}
