package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Material activo disponible para el tutor dentro del alcance de la unidad. */
@Service
public class TutorMaterials {
  /** Consulta de documentos activos. */
  private final RagActiveDocumentQueryPort documents;
  /** Alcance opcional por unidad. */
  private final TutorUnitScope unitScope;

  /** @param documentsParam consulta de documentos activos
   * @param unitScopeParam alcance opcional por unidad */
  public TutorMaterials(RagActiveDocumentQueryPort documentsParam, Optional<TutorUnitScope> unitScopeParam) {
    this.documents = documentsParam;
    this.unitScope = unitScopeParam.orElse(null);
  }

  /** @param id identificador del documento
   * @param name nombre visible */
  public record Item(UUID id, String name) { }

  /** @param course cohorte
   * @param section sección opcional
   * @return documentos con nombre en el alcance */
  public List<Item> list(UUID course, UUID section) {
    var all = documents.findActiveByCourse(course);
    var allowed = unitScope != null && section != null
        ? unitScope.documentsFor(course, section) : Optional.<Set<UUID>>empty();
    return all.stream().filter(d -> allowed.isEmpty() || allowed.get().contains(d.id()))
        .filter(d -> d.metadata() != null && d.metadata().fileName() != null
            && !d.metadata().fileName().isBlank())
        .map(d -> new Item(d.id(), d.metadata().fileName().strip())).toList();
  }

  /** @param course cohorte
   * @param section sección opcional
   * @param requested documentos pedidos
   * @return intersección no vacía con el alcance permitido */
  public Set<UUID> resolve(UUID course, UUID section, List<UUID> requested) {
    Set<UUID> selected = list(course, section).stream().map(Item::id)
        .filter(requested::contains).collect(Collectors.toUnmodifiableSet());
    if (selected.isEmpty()) {
      throw CatalogCodes.unprocessable("Ningún documento seleccionado está disponible", "document_ids",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
    return selected;
  }
}
