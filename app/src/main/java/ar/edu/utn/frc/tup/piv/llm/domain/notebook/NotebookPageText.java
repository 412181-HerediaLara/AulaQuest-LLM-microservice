package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

/** Texto leído de una página de una fuente propia: un fragmento guardado o la
 * página ya armada con sus fragmentos.
 * @param pageNumber página de la fuente
 * @param text texto plano */
public record NotebookPageText(int pageNumber, String text) { }
