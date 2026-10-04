package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDecodeResult;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Frontera HTTP de entrada en snake_case para indexar la descripción
 * decodificada de un diagrama como contenido buscable del documento. */
public record DiagramDecodeRequest(
    @JsonProperty("image_index") int imageIndex,
    @JsonProperty("page_number") int pageNumber,
    Classification classification,
    String interpretacion,
    @JsonProperty("mermaid_code") String mermaidCode,
    @JsonProperty("elementos_encontrados") List<String> elementosEncontrados) {

  /** @return el resultado de dominio equivalente. */
  public DiagramDecodeResult toDomain() {
    return new DiagramDecodeResult(
        imageIndex,
        pageNumber,
        classification == null
            ? null
            : new DiagramDecodeResult.DiagramClassification(
                classification.tituloDetectado(), classification.tipoDiagrama()),
        interpretacion,
        mermaidCode,
        elementosEncontrados);
  }

  /** @param result resultado de dominio.
   * @return el DTO de frontera equivalente. */
  public static DiagramDecodeRequest from(DiagramDecodeResult result) {
    return new DiagramDecodeRequest(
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
