package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Lectura del material del curso-cohorte que necesita el generador. Interfaz
 * propia: el RAG es de otro equipo y no se modifica; un adaptador futuro la
 * implementa consumiéndolo tal como está.
 */
public interface GeneratorMaterialPort {

  /**
   * Documentos activos de la cohorte, que el docente puede elegir.
   *
   * @param courseCohortId curso-cohorte
   * @return documentos activos, ordenados por nombre; vacío si no hay ninguno
   */
  List<MaterialDocument> activeDocuments(UUID courseCohortId);

  /**
   * Documentos pedidos de la cohorte que siguen activos; los demás se omiten.
   *
   * @param courseCohortId curso-cohorte del pedido
   * @param documentIds documentos elegidos por el docente
   * @return documentos activos de esa cohorte
   */
  List<MaterialDocument> activeDocuments(UUID courseCohortId, Collection<UUID> documentIds);

  /** Fragmentos de un documento activo de la cohorte dentro de un rango.
   * @param courseCohortId curso-cohorte del pedido
   * @param documentId documento
   * @param pageFrom primera página incluida
   * @param pageTo última página incluida
   * @return fragmentos del rango */
  List<SourceFragment> fragments(UUID courseCohortId, UUID documentId, int pageFrom, int pageTo);

  /**
   * Fragmentos que ya respaldaron preguntas de evaluaciones anteriores.
   *
   * @param courseCohortId curso-cohorte del pedido
   * @return identificadores de fragmentos ya usados
   */
  Set<UUID> usedFragmentIds(UUID courseCohortId);
}
