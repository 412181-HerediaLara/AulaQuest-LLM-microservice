package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Material simulado en memoria para probar el generador sin tocar el RAG. No
 * es un bean: quien lo necesita (pruebas, demo local) lo instancia y lo
 * carga. Respeta las reglas del adaptador real: documentos activos y de la
 * cohorte.
 */
public final class InMemoryGeneratorMaterialAdapter implements GeneratorMaterialPort {

  /** Documentos por identificador. */
  private final Map<UUID, StoredDocument> documents;
  /** Fragmentos por documento. */
  private final Map<UUID, List<SourceFragment>> fragmentsByDocument;
  /** Fragmentos usados por evaluaciones anteriores, por cohorte. */
  private final Map<UUID, Set<UUID>> usedByCohort;

  /** Crea un material vacío. */
  public InMemoryGeneratorMaterialAdapter() {
    this.documents = new ConcurrentHashMap<>();
    this.fragmentsByDocument = new ConcurrentHashMap<>();
    this.usedByCohort = new ConcurrentHashMap<>();
  }

  /**
   * Agrega un documento activo a una cohorte.
   *
   * @param courseCohortId cohorte propietaria
   * @param document documento a agregar
   */
  public void addDocument(UUID courseCohortId, MaterialDocument document) {
    documents.put(document.id(), new StoredDocument(courseCohortId, document, true));
    fragmentsByDocument.putIfAbsent(document.id(), new CopyOnWriteArrayList<>());
  }

  /**
   * Agrega un fragmento a su documento.
   *
   * @param fragment fragmento con su documento de origen
   */
  public void addFragment(SourceFragment fragment) {
    fragmentsByDocument
        .computeIfAbsent(fragment.documentId(), id -> new CopyOnWriteArrayList<>())
        .add(fragment);
  }

  /**
   * Retira un documento: deja de ofrecerse pero conserva sus fragmentos.
   *
   * @param documentId documento a retirar
   */
  public void retire(UUID documentId) {
    documents.computeIfPresent(
        documentId, (id, stored) -> new StoredDocument(stored.cohortId(), stored.document(), false));
  }

  /**
   * Marca un fragmento como usado por una evaluación anterior.
   *
   * @param courseCohortId cohorte
   * @param fragmentId fragmento usado
   */
  public void markUsed(UUID courseCohortId, UUID fragmentId) {
    usedByCohort
        .computeIfAbsent(courseCohortId, id -> ConcurrentHashMap.newKeySet())
        .add(fragmentId);
  }

  @Override
  public List<MaterialDocument> activeDocuments(UUID courseCohortId) {
    return documents.values().stream()
        .filter(stored -> isActiveIn(stored, courseCohortId))
        .map(StoredDocument::document)
        .sorted(Comparator.comparing(MaterialDocument::name))
        .toList();
  }

  @Override
  public List<MaterialDocument> activeDocuments(UUID courseCohortId, Collection<UUID> documentIds) {
    return documentIds.stream()
        .map(documents::get)
        .filter(stored -> isActiveIn(stored, courseCohortId))
        .map(StoredDocument::document)
        .toList();
  }

  @Override
  public List<SourceFragment> fragments(
      UUID courseCohortId, UUID documentId, int pageFrom, int pageTo) {
    if (!isActiveIn(documents.get(documentId), courseCohortId)) {
      return List.of();
    }
    return fragmentsByDocument.getOrDefault(documentId, List.of()).stream()
        .filter(fragment -> fragment.pageNumber() >= pageFrom && fragment.pageNumber() <= pageTo)
        .toList();
  }

  @Override
  public Set<UUID> usedFragmentIds(UUID courseCohortId) {
    return Set.copyOf(usedByCohort.getOrDefault(courseCohortId, Set.of()));
  }

  private static boolean isActiveIn(StoredDocument stored, UUID courseCohortId) {
    return stored != null && stored.active() && stored.cohortId().equals(courseCohortId);
  }

  /**
   * Documento con su cohorte y su vigencia.
   *
   * @param cohortId cohorte propietaria
   * @param document documento
   * @param active si sigue activo
   */
  private record StoredDocument(UUID cohortId, MaterialDocument document, boolean active) { }
}
