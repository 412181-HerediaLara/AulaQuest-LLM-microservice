package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDecodeResult;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Frontera HTTP en snake_case del resultado de decodificar una imagen a una
 * descripción textual de diagrama. */
public record DiagramDecodeResponse(
    @JsonProperty("image_index") int imageIndex,
    @JsonProperty("page_number") int pageNumber,
    Classification classification,
    String interpretacion,
    @JsonProperty("mermaid_code") String mermaidCode,
    @JsonProperty("elementos_encontrados") List<String> elementosEncontrados) {

  /** @param result resultado de dominio.
   * @return el DTO de frontera equivalente. */
  public static DiagramDecodeResponse from(DiagramDecodeResult result) {
    return new DiagramDecodeResponse(
        result.imageIndex(),
        result.pageNumber(),
        result.classification() == null
            ? null
            : new Classification(
                result.classification().tituloDetectado(),
                result.classification().tipoDiagrama()),
        result.interpretacion(),
        result.mermaidCode(),
        result.elementosEncontrados());
  }

  /** Título inferido y tipo de diagrama detectado. */
  public record Classification(
      @JsonProperty("titulo_detectado") String tituloDetectado,
      @JsonProperty("tipo_diagrama") String tipoDiagrama) { }
}
