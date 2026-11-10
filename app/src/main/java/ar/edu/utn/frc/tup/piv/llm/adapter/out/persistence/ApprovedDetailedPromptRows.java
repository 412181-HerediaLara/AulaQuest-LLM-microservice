package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Columnas del prompt detallado aprobado de {@code rubric_version_v2} (alias
 * {@code v}) y su lectura, compartidas por los repositorios que lo consultan. */
final class ApprovedDetailedPromptRows {
  /** Columnas que lee {@link #map}. */
  static final String COLUMNS = "v.id, v.detailed_prompt, v.detailed_prompt_origin,"
      + " v.detailed_prompt_generator_version, v.detailed_prompt_approved_by, v.detailed_prompt_approved_at";

  private ApprovedDetailedPromptRows() {
  }

  /** @param rs fila con {@link #COLUMNS}
   * @param row número de fila
   * @return el prompt aprobado
   * @throws SQLException si falla la lectura */
  static ApprovedDetailedPrompt map(ResultSet rs, int row) throws SQLException {
    return new ApprovedDetailedPrompt(rs.getObject("id", UUID.class), rs.getString("detailed_prompt"),
        rs.getString("detailed_prompt_origin"), rs.getString("detailed_prompt_generator_version"),
        new ApprovedDetailedPrompt.Approval(rs.getObject("detailed_prompt_approved_by", UUID.class),
            rs.getObject("detailed_prompt_approved_at", OffsetDateTime.class).toInstant()));
  }
}
