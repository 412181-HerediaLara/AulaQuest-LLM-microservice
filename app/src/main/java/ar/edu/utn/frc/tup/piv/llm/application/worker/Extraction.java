package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import java.util.List;

/** Resultado de extraer un material de la ingesta.
 * @param pages páginas extraídas, en orden
 * @param bytes contenido crudo, o {@code null} para
 *     LINK/VIDEO/REPOSITORY */
record Extraction(List<ExtractedPage> pages, byte[] bytes) { }
