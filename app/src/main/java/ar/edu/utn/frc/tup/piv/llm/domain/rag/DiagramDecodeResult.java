package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** @param imageIndex índice de la imagen dentro del PDF
 * @param pageNumber página donde aparece la imagen
 * @param classification título y tipo inferidos para el diagrama
 * @param interpretacion descripción textual de lo que representa el diagrama
 * @param mermaidCode representación del diagrama en sintaxis Mermaid.js
 * @param elementosEncontrados elementos/entidades detectados dentro */
public record DiagramDecodeResult(
    int imageIndex,
    int pageNumber,
    DiagramClassification classification,
    String interpretacion,
    String mermaidCode,
    List<String> elementosEncontrados) {

  /** Valor de {@link DiagramClassification#tipoDiagrama} cuando no se pudo
   * inferir el tipo de diagrama. */
  public static final String TIPO_DESCONOCIDO = "DESCONOCIDO";

  /** Título inferido y tipo de diagrama detectado, o {@link #TIPO_DESCONOCIDO}.
   * @param tituloDetectado título inferido para el diagrama
   * @param tipoDiagrama tipo de diagrama inferido */
  public record DiagramClassification(String tituloDetectado, String tipoDiagrama) { }

  /** @param imageIndex índice de la imagen dentro del PDF
   * @return un resultado vacío/placeholder */
  public static DiagramDecodeResult vacio(int imageIndex) {
    return new DiagramDecodeResult(
        imageIndex,
        1,
        new DiagramClassification("Figura no identificada", TIPO_DESCONOCIDO),
        "No se pudo extraer la interpretación de la figura solicitada.",
        "graph TD\n  A[\"Figura no identificada\"]",
        List.of());
  }
}
