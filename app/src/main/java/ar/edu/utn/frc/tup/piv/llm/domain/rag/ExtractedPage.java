package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** El texto de una página de PDF, ya limpiado de espacios/saltos superfluos.
 * Portado de `demoLLMSpringAi/.../PdfTextExtractorService.ExtractedPage`.
 * @param pageNumber número de página, 1-based
 * @param text texto de la página ya limpiado */
public record ExtractedPage(int pageNumber, String text) { }
