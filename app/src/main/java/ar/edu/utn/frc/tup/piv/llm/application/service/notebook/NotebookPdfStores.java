package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfJobPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import org.springframework.stereotype.Component;

/** Dónde queda un PDF pedido (SDD 22): su trabajo, su fuente y su lugar.
 * @param jobs cola de los PDF
 * @param sources fuentes propias
 * @param files tope de archivos, que comparte con los archivos subidos */
@Component
public record NotebookPdfStores(NotebookPdfJobPort jobs, NotebookSourcePort sources, NotebookFileGate files) { }
