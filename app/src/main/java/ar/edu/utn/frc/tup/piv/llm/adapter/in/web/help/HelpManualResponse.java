package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import java.time.Instant;
import java.util.UUID;

// Respuesta HTTP de un manual de ayuda (metadatos, sin el PDF).
public record HelpManualResponse(
    UUID id,
    String scope,
    @JsonProperty("organization_id") UUID organizationId,
    String audience,
    int version,
    String status,
    @JsonProperty("file_name") String fileName,
    @JsonProperty("file_size_bytes") long fileSizeBytes,
    @JsonProperty("page_count") int pageCount,
    @JsonProperty("chunk_count") int chunkCount,
    @JsonProperty("failure_reason") String failureReason,
    @JsonProperty("uploaded_by") UUID uploadedBy,
    @JsonProperty("created_at") Instant createdAt,
    @JsonProperty("activated_at") Instant activatedAt,
    @JsonProperty("source_format") String sourceFormat,
    @JsonInclude(JsonInclude.Include.NON_NULL) HelpPublishReportResponse report) {

  /** Constructor de compatibilidad: sin formato de origen ni reporte. */
  public HelpManualResponse(UUID idParam, String scopeParam, UUID organizationIdParam, String audienceParam, int versionParam,
      String statusParam, String fileNameParam, long fileSizeBytesParam, int pageCountParam, int chunkCountParam,
      String failureReasonParam, UUID uploadedByParam, Instant createdAtParam, Instant activatedAtParam) {
    this(idParam, scopeParam, organizationIdParam, audienceParam, versionParam, statusParam, fileNameParam,
        fileSizeBytesParam, pageCountParam, chunkCountParam, failureReasonParam, uploadedByParam,
        createdAtParam, activatedAtParam, "PDF", null);
  }

  /**
   * Mapea una entidad de manual a su respuesta.
   *
   * @param manual entidad de manual
   * @return respuesta de manual
   */
  public static HelpManualResponse fromDomain(HelpManual manual) {
    return new HelpManualResponse(
        manual.id(), manual.scope().name(), manual.organizationId(),
        manual.audience().name(), manual.version(), manual.status().name(),
        manual.fileName(), manual.fileSizeBytes(), manual.pageCount(),
        manual.chunkCount(), manual.failureReason(), manual.uploadedBy(),
        manual.createdAt(), manual.activatedAt(), manual.sourceFormat().name(),
        HelpPublishReportResponse.fromDomain(manual.report()));
  }
}
