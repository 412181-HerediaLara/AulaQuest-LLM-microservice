package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagSupportSettingsPort.RagSupportSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Frontera HTTP en snake_case de la política de respaldo RAG. Espejo de
 * {@code RagSupportPolicy} del contrato v1; no expone {@link SupportPolicy} ni
 * {@link RagSupportSettings} al cable. */
public record RagSupportPolicyResponse(
    @JsonProperty("min_score") double minScore,
    @JsonProperty("top_k") int topK,
    @JsonProperty("min_chunks") int minChunks,
    @JsonProperty("exclude_suspect_chunks") boolean excludeSuspectChunks,
    @JsonProperty("updated_at") OffsetDateTime updatedAt,
    @JsonProperty("updated_by") UUID updatedBy) {

  /** @param settings parámetros vigentes de la política.
   * @return el DTO de frontera equivalente. */
  public static RagSupportPolicyResponse from(RagSupportSettings settings) {
    SupportPolicy policy = settings.policy();
    return new RagSupportPolicyResponse(
        policy.minScore(),
        policy.topK(),
        policy.minChunks(),
        settings.excludeSuspectChunks(),
        settings.updatedAt(),
        settings.updatedBy());
  }
}
