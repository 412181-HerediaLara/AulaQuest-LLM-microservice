package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Resultado de extraer el texto de un documento conservando la paginación (citas RAG
 * precisas).
 * @param totalPages cantidad total de páginas del documento
 * @param pages texto extraído de cada página, en orden
 * @param fullText texto completo del documento concatenado */
public record ExtractedDocument(int totalPages, List<ExtractedPage> pages, String fullText) { }
