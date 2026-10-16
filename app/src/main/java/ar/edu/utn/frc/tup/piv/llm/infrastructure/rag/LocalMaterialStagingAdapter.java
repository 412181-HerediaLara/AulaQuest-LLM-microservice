package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialStagingPort;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Staging del material en un directorio local (en el server, un volumen del
 * contenedor). Cada copia es un archivo por material y versión; se escribe a un
 * temporal y se renombra, para que el worker nunca lea una copia a medias. Las
 * copias que quedan huérfanas (material retirado antes de indexarse, job que no
 * llegó a cerrarse) se borran al vencer su antigüedad máxima. */
@Component
public final class LocalMaterialStagingAdapter implements MaterialStagingPort {

  /** Diagnóstico de escrituras y lecturas fallidas. */
  private static final Logger LOG = LoggerFactory.getLogger(LocalMaterialStagingAdapter.class);

  /** Una clave válida: el UUID del material y su versión, sin separadores de ruta. */
  private static final Pattern SAFE_KEY = Pattern.compile("[A-Za-z0-9-]{1,80}");

  /** Extensión de las copias. */
  private static final String SUFFIX = ".bin";

  /** Bytes en un megabyte. */
  private static final long BYTES_PER_MB = 1024L * 1024L;

  /** Interruptor del staging. */
  private final boolean enabled;
  /** Directorio de las copias. */
  private final Path directory;
  /** Antigüedad a partir de la cual una copia se considera huérfana. */
  private final Duration maxAge;
  /** Tope de bytes de todas las copias juntas, para no llenar el disco. */
  private final long maxTotalBytes;
  /** Reloj inyectable para la limpieza. */
  private final Clock clock;

  /** @param enabledParam interruptor del staging
   * @param directoryParam directorio de las copias
   * @param maxAgeHoursParam horas tras las cuales una copia huérfana se borra
   * @param maxTotalMbParam tope de MB de todas las copias juntas
   * @param clockParam reloj del servicio */
  public LocalMaterialStagingAdapter(
      @Value("${llm.rag.staging.enabled:true}") boolean enabledParam,
      @Value("${llm.rag.staging.dir:${java.io.tmpdir}/llm-rag-staging}") String directoryParam,
      @Value("${llm.rag.staging.max-age-hours:24}") long maxAgeHoursParam,
      @Value("${llm.rag.staging.max-total-mb:500}") long maxTotalMbParam,
      Clock clockParam) {
    this.enabled = enabledParam;
    this.directory = Path.of(directoryParam);
    this.maxAge = Duration.ofHours(maxAgeHoursParam);
    this.maxTotalBytes = maxTotalMbParam * BYTES_PER_MB;
    this.clock = clockParam;
  }

  /** Sincronizado: medir el tope y escribir van juntos, así dos descargas
   * simultáneas no lo pasan entre las dos. */
  @Override
  public synchronized void put(String key, byte[] bytes) {
    if (!enabled || bytes == null || !isSafe(key)) {
      return;
    }
    try {
      Files.createDirectories(directory);
      purgeExpired();
      if (stagedBytes() + bytes.length > maxTotalBytes) {
        // Sin copia el worker descarga por la URL, como antes del staging.
        LOG.warn("Staging de material lleno; no se guarda la copia de {}", key);
        return;
      }
      Path temporary = Files.createTempFile(directory, key, ".tmp");
      Files.write(temporary, bytes);
      Files.move(temporary, file(key), StandardCopyOption.REPLACE_EXISTING,
          StandardCopyOption.ATOMIC_MOVE);
    } catch (IOException | RuntimeException failure) {
      LOG.warn("No se pudo guardar la copia temporal del material {}: {}", key,
          failure.getMessage());
    }
  }

  @Override
  public boolean accepts(long sizeBytes) {
    if (!enabled) {
      return false;
    }
    try {
      Files.createDirectories(directory);
      return stagedBytes() + sizeBytes <= maxTotalBytes;
    } catch (IOException | RuntimeException failure) {
      LOG.warn("No se pudo medir el staging de material: {}", failure.getMessage());
      return false;
    }
  }

  @Override
  public Optional<byte[]> get(String key) {
    if (!enabled || !isSafe(key)) {
      return Optional.empty();
    }
    Path file = file(key);
    if (!Files.isRegularFile(file)) {
      return Optional.empty();
    }
    try {
      return Optional.of(Files.readAllBytes(file));
    } catch (IOException failure) {
      LOG.warn("No se pudo leer la copia temporal del material {}: {}", key,
          failure.getMessage());
      return Optional.empty();
    }
  }

  @Override
  public void delete(String key) {
    if (!enabled || !isSafe(key)) {
      return;
    }
    try {
      Files.deleteIfExists(file(key));
    } catch (IOException failure) {
      LOG.warn("No se pudo borrar la copia temporal del material {}: {}", key,
          failure.getMessage());
    }
  }

  /** Borra las copias más viejas que {@link #maxAge}. */
  void purgeExpired() {
    Instant limit = clock.instant().minus(maxAge);
    try (Stream<Path> files = Files.list(directory)) {
      files.filter(path -> isOlderThan(path, limit)).forEach(this::deleteQuietly);
    } catch (IOException failure) {
      LOG.warn("No se pudo limpiar el staging de material: {}", failure.getMessage());
    }
  }

  /** @return bytes que ocupan hoy las copias (y temporales a medio escribir) */
  long stagedBytes() throws IOException {
    try (Stream<Path> files = Files.list(directory)) {
      return files.mapToLong(LocalMaterialStagingAdapter::sizeOrZero).sum();
    }
  }

  private static long sizeOrZero(Path path) {
    try {
      return Files.size(path);
    } catch (IOException failure) {
      return 0L;
    }
  }

  private static boolean isOlderThan(Path path, Instant limit) {
    try {
      return Files.getLastModifiedTime(path).toInstant().isBefore(limit);
    } catch (IOException failure) {
      return false;
    }
  }

  private void deleteQuietly(Path path) {
    try {
      Files.deleteIfExists(path);
    } catch (IOException failure) {
      LOG.debug("No se pudo borrar {}: {}", path.getFileName(), failure.getMessage());
    }
  }

  private Path file(String key) {
    return directory.resolve(key + SUFFIX);
  }

  private static boolean isSafe(String key) {
    return key != null && SAFE_KEY.matcher(key).matches();
  }
}
