package ar.edu.utn.frc.tup.piv.llm.application.service.help;

/**
 * Página individual extraída de un archivo PDF de manual de ayuda.
 *
 * @param pageNumber número de página (1-based)
 * @param text contenido textual extraído
 */
public record HelpExtractedPage(int pageNumber, String text) {
}
