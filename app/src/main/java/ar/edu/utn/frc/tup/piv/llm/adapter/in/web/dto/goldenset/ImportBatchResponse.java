package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.ImportBatch;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Frontera HTTP en snake_case de {@link ImportBatch}: lote de importación de
 * golden set sin exponer el tipo de {@code domain}. */
public record ImportBatchResponse(
    UUID id,
    @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
    String format,
    String state,
    int rows) {

  /** @param source lote de dominio
   * @return el DTO de frontera equivalente */
  public static ImportBatchResponse from(ImportBatch source) {
    return new ImportBatchResponse(
        source.id(), source.goldenSetVersionId(), source.format(), source.state(), source.rows());
  }
}
