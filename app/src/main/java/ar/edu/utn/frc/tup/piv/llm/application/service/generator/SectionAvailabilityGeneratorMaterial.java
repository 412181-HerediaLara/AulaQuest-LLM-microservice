package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.PublicMaterialService;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Material del generador sin los documentos de secciones fuera de su ventana de
 * disponibilidad en Cursos. Un documento cerrado no se ofrece, no se acepta como
 * pedido y no aporta fragmentos, así el generador no usa material que el alumno
 * todavía no puede abrir.
 */
public final class SectionAvailabilityGeneratorMaterial implements GeneratorMaterialPort {

  /** Lectura del material sin restricciones. */
  private final GeneratorMaterialPort delegate;
  /** Documentos de secciones cerradas, según Cursos. */
  private final PublicMaterialService availability;

  /**
   * Crea el decorador.
   *
   * @param delegateParam lectura del material sin restricciones
   * @param availabilityParam disponibilidad de las secciones en Cursos
   */
  public SectionAvailabilityGeneratorMaterial(
      GeneratorMaterialPort delegateParam, PublicMaterialService availabilityParam) {
    this.delegate = delegateParam;
    this.availability = availabilityParam;
  }

  @Override
  public List<MaterialDocument> activeDocuments(UUID courseCohortId) {
    Set<UUID> closed = availability.closedDocumentsFor(courseCohortId);
    return delegate.activeDocuments(courseCohortId).stream()
        .filter(document -> !closed.contains(document.id()))
        .toList();
  }

  @Override
  public List<MaterialDocument> activeDocuments(UUID courseCohortId, Collection<UUID> documentIds) {
    Set<UUID> closed = availability.closedDocumentsFor(courseCohortId);
    return delegate.activeDocuments(courseCohortId, documentIds).stream()
        .filter(document -> !closed.contains(document.id()))
        .toList();
  }

  @Override
  public List<SourceFragment> fragments(
      UUID courseCohortId, UUID documentId, int pageFrom, int pageTo) {
    if (availability.closedDocumentsFor(courseCohortId).contains(documentId)) {
      return List.of();
    }
    return delegate.fragments(courseCohortId, documentId, pageFrom, pageTo);
  }

  @Override
  public Set<UUID> usedFragmentIds(UUID courseCohortId) {
    return delegate.usedFragmentIds(courseCohortId);
  }
}
