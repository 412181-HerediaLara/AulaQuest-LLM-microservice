package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialStagingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

/** Obtiene el binario de un material por referencia: la copia que se bajó al
 * recibir el evento, si existe, o la descarga por la URL prefirmada. La huella
 * se recalcula sobre la copia, así que el worker verifica la integridad igual
 * que con una descarga (#7606). */
final class MaterialFetcher {

  /** Descarga por URL prefirmada. */
  private final ObjectDownloadPort objectDownload;

  /** Copia temporal hasta indexar. */
  private final MaterialStagingPort staging;

  /** @param objectDownloadParam descarga por URL prefirmada
   * @param stagingParam copia temporal hasta indexar */
  MaterialFetcher(ObjectDownloadPort objectDownloadParam, MaterialStagingPort stagingParam) {
    this.objectDownload = objectDownloadParam;
    this.staging = stagingParam;
  }

  /** Una copia cuya huella no coincide con la declarada (dañada en disco) se
   * borra y se descarga por la URL; el worker valida la huella de lo que vuelva.
   * @param job trabajo FILE por referencia
   * @return el binario y su SHA-256 */
  DownloadedObject fetch(RagIngestionJob job) {
    Optional<byte[]> staged = staging.get(key(job));
    if (staged.isPresent()) {
      String hash = sha256(staged.get());
      if (hash.equalsIgnoreCase(job.source().contentHash())) {
        return new DownloadedObject(staged.get(), hash);
      }
      staging.delete(key(job));
    }
    return objectDownload.download(job.url(), job.traceparent(), job.requestId());
  }

  /** Borra la copia cuando el trabajo ya no se va a reintentar.
   * @param job trabajo cerrado */
  void release(RagIngestionJob job) {
    staging.delete(key(job));
  }

  private static String key(RagIngestionJob job) {
    return MaterialStagingPort.key(job.contentId(), job.version());
  }

  private static String sha256(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 no disponible en la JVM", impossible);
    }
  }
}
