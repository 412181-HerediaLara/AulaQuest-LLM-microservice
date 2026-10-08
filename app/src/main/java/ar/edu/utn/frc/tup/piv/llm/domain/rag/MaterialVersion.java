package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.time.OffsetDateTime;
import java.util.UUID;

/** @param documentId documento de la versión (#3980), o {@code null} en ingesta
 * @param version número de versión del material
 * @param state estado según {@link MaterialVersionState}
 * @param contentHash SHA-256 del contenido, o {@code null} si aún no se indexó
 * @param createdAt alta de la versión (documento o trabajo)
 * @param retiredAt instante del retiro, o {@code null} */
public record MaterialVersion(
    UUID documentId,
    int version,
    MaterialVersionState state,
    String contentHash,
    OffsetDateTime createdAt,
    OffsetDateTime retiredAt) {

  /** @return si la versión es la que usan hoy las búsquedas */
  public boolean active() {
    return state == MaterialVersionState.ACTIVE;
  }
}
