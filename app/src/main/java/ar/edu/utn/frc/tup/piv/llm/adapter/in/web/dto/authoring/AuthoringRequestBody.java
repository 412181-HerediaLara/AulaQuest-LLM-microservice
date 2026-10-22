package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

/** Alta de un pedido de ChangeSet en snake_case.
 * @param challengeId desafío
 * @param baseRevision revisión vista por Prácticos
 * @param snapshotSha256 hash del manifiesto
 * @param instruction instrucción del docente
 * @param snapshot archivos del manifiesto */
public record AuthoringRequestBody(
    @JsonProperty("challenge_id") UUID challengeId,
    @JsonProperty("base_revision") String baseRevision,
    @JsonProperty("snapshot_sha256") String snapshotSha256,
    String instruction,
    List<SnapshotItem> snapshot) {

  /** @return los archivos del snapshot en el modelo de dominio */
  public List<SnapshotFile> files() {
    return snapshot == null
        ? null
        : snapshot.stream()
            .map(item -> item == null ? null : new SnapshotFile(item.path, item.content, item.sha256))
            .toList();
  }

  /** Archivo del manifiesto en snake_case.
   * @param path ruta
   * @param content contenido
   * @param sha256 hash del contenido */
  public record SnapshotItem(String path, String content, String sha256) { }
}
