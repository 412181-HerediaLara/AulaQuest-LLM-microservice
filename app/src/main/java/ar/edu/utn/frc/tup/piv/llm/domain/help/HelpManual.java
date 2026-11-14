package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

// Manual de ayuda de la plataforma (inmutable). Componentes: id, alcance,
// organización (null en plataforma), audiencia, versión, estado, datos del
// archivo PDF y su contenido, motivo de fallo, autor y fechas.
public record HelpManual(
    UUID id,
    HelpScope scope,
    UUID organizationId,
    HelpAudience audience,
    int version,
    HelpManualStatus status,
    String fileName,
    long fileSizeBytes,
    int pageCount,
    int chunkCount,
    byte[] pdfBytes,
    String failureReason,
    UUID uploadedBy,
    Instant createdAt,
    Instant activatedAt,
    HelpSourceFormat sourceFormat,
    HelpPublishReport report) {

  /** Versión mínima válida. */
  private static final int MIN_VERSION = 1;

  /** Compatibility constructor.
   * @param idParam existing id value
   * @param scopeParam existing scope value
   * @param organizationIdParam existing organizationId value
   * @param audienceParam existing audience value
   * @param versionParam existing version value
   * @param statusParam existing status value
   * @param fileNameParam existing fileName value
   * @param fileSizeBytesParam existing fileSizeBytes value
   * @param pageCountParam existing pageCount value
   * @param chunkCountParam existing chunkCount value
   * @param pdfBytesParam existing pdfBytes value
   * @param failureReasonParam existing failureReason value
   * @param uploadedByParam existing uploadedBy value
   * @param createdAtParam existing createdAt value
   * @param activatedAtParam existing activatedAt value
   */
  public HelpManual(UUID idParam, HelpScope scopeParam, UUID organizationIdParam, HelpAudience audienceParam,
      int versionParam, HelpManualStatus statusParam, String fileNameParam, long fileSizeBytesParam, int pageCountParam,
      int chunkCountParam, byte[] pdfBytesParam, String failureReasonParam, UUID uploadedByParam, Instant createdAtParam,
      Instant activatedAtParam) {
    this(idParam, scopeParam, organizationIdParam, audienceParam, versionParam, statusParam, fileNameParam,
        fileSizeBytesParam, pageCountParam, chunkCountParam, pdfBytesParam, failureReasonParam,
        uploadedByParam, createdAtParam, activatedAtParam, HelpSourceFormat.PDF, null);
  }

  /**
   * Valida invariantes defensivas del manual de ayuda.
   */
  public HelpManual {
    Objects.requireNonNull(scope, "scope es obligatorio");
    Objects.requireNonNull(audience, "audience es obligatoria");
    Objects.requireNonNull(status, "status es obligatorio");
    Objects.requireNonNull(fileName, "fileName es obligatorio");
    Objects.requireNonNull(uploadedBy, "uploadedBy es obligatorio");
    if (version < MIN_VERSION) {
      throw new IllegalArgumentException("version debe ser >= 1");
    }
    if (scope == HelpScope.PLATFORM && organizationId != null) {
      throw new IllegalArgumentException("Un manual de plataforma no debe tener organizationId");
    }
    if (scope == HelpScope.ORGANIZATION && organizationId == null) {
      throw new IllegalArgumentException("Un manual de organización requiere organizationId");
    }
    if (fileSizeBytes < 0) {
      throw new IllegalArgumentException("fileSizeBytes no puede ser negativo");
    }
  }

  /**
   * Crea una copia con el nuevo estado y motivo de fallo opcional.
   *
   * @param newStatus nuevo estado
   * @param reason motivo de fallo (o null)
   * @param activationTime instante de activación (o null)
   * @return nueva instancia actualizada
   */
  public HelpManual withStatus(HelpManualStatus newStatus, String reason, Instant activationTime) {
    return new HelpManual(
        id,
        scope,
        organizationId,
        audience,
        version,
        newStatus,
        fileName,
        fileSizeBytes,
        pageCount,
        chunkCount,
        pdfBytes,
        reason,
        uploadedBy,
        createdAt,
        activationTime, sourceFormat, report);
  }
}
