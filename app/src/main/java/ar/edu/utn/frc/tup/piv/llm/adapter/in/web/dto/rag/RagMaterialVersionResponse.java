package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialVersionQueryService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersion;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;

// Versión de un material para la UI docente (#3987), en snake_case como el
// resto de /rag/**: estado de la máquina de versiones, hash abreviado y fechas.
public record RagMaterialVersionResponse(
    @JsonProperty("document_id") UUID documentId,
    int version,
    String state,
    boolean active,
    @JsonProperty("content_hash_short") String contentHashShort,
    @JsonProperty("created_at") OffsetDateTime createdAt,
    @JsonProperty("activated_at") OffsetDateTime activatedAt,
    @JsonProperty("retired_at") OffsetDateTime retiredAt) {

  /** Caracteres del SHA-256 que se muestran en la UI. */
  static final int SHORT_HASH_LENGTH = 12;

  /** @param listing versión con su última activación
   * @return el DTO de frontera equivalente */
  public static RagMaterialVersionResponse from(RagMaterialVersionQueryService.Listing listing) {
    MaterialVersion version = listing.version();
    return new RagMaterialVersionResponse(
        version.documentId(),
        version.version(),
        version.state().name().toLowerCase(Locale.ROOT),
        version.active(),
        shortHash(version.contentHash()),
        version.createdAt(),
        listing.activatedAt(),
        version.retiredAt());
  }

  private static String shortHash(String hash) {
    if (hash == null || hash.length() <= SHORT_HASH_LENGTH) {
      return hash;
    }
    return hash.substring(0, SHORT_HASH_LENGTH);
  }
}
