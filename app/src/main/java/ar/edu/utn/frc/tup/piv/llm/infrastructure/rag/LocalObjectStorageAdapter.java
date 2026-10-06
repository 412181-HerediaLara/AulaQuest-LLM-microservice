package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectStoragePort;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Almacenamiento de objetos en disco local para el laboratorio (HU #3989,
 * tarea 3994). Devuelve la referencia {@code bucket/key}; el binario queda en
 * {@code basePath/bucket/key}. En plataforma se reemplaza por S3/MinIO sin
 * tocar el dominio. Apagado por defecto: no persiste nada. */
@Component
public final class LocalObjectStorageAdapter implements ObjectStoragePort {

  /** Diagnóstico de escrituras fallidas. */
  private static final Logger LOG = LoggerFactory.getLogger(LocalObjectStorageAdapter.class);

  /** Interruptor del almacenamiento. */
  private final boolean enabled;
  /** Directorio raíz del almacenamiento local. */
  private final String basePath;
  /** Bucket lógico. */
  private final String bucket;

  /** @param enabledParam interruptor del almacenamiento
   * @param basePathParam directorio raíz local
   * @param bucketParam bucket lógico */
  public LocalObjectStorageAdapter(
      @Value("${llm.rag.object-storage.enabled:false}") boolean enabledParam,
      @Value("${llm.rag.object-storage.base-path:/tmp/llm-object-storage}") String basePathParam,
      @Value("${llm.rag.object-storage.bucket:llm-rag-material}") String bucketParam) {
    this.enabled = enabledParam;
    this.basePath = basePathParam;
    this.bucket = bucketParam;
  }

  @Override
  public Optional<String> put(byte[] content, String key) {
    if (!enabled || content == null || content.length == 0 || key == null || key.isBlank()) {
      return Optional.empty();
    }
    try {
      Path target = Paths.get(basePath, bucket, key);
      Files.createDirectories(target.getParent());
      Files.write(target, content);
      return Optional.of(bucket + "/" + key);
    } catch (IOException | RuntimeException failure) {
      LOG.warn("No se pudo guardar el objeto {}: {}", key, failure.getMessage());
      return Optional.empty();
    }
  }
}
