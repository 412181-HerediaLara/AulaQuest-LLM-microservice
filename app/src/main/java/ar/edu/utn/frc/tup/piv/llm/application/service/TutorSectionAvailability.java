package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentMaterialScope;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Quita del material del tutor los documentos de secciones que el alumno no
 * tiene disponibles según Cursos (ventana de fechas, grupo o completitud).
 * Apagado por defecto con {@code llm.rag.section-availability.enabled}. */
@Service
public class TutorSectionAvailability {
  /** Propiedad que enciende la exclusión en el tutor y en el generador. */
  public static final String PROPERTY = "llm.rag.section-availability.enabled";
  /** Consulta de documentos activos. */
  private final RagActiveDocumentQueryPort documents;
  /** Alcance opcional por unidad. */
  private final TutorUnitScope unitScope;
  /** Secciones disponibles para el alumno según Cursos, o {@code null}. */
  private final StudentMaterialScope studentScope;
  /** Si se excluye el material de secciones fuera de su ventana. */
  private final boolean enabled;

  /** @param documentsParam consulta de documentos activos
   * @param unitScopeParam alcance opcional por unidad
   * @param studentScopeParam secciones disponibles para el alumno en Cursos
   * @param enabledParam si se excluye el material de secciones cerradas */
  @Autowired
  public TutorSectionAvailability(
      RagActiveDocumentQueryPort documentsParam,
      Optional<TutorUnitScope> unitScopeParam,
      Optional<StudentMaterialScope> studentScopeParam,
      @Value("${" + PROPERTY + ":false}") boolean enabledParam) {
    this.documents = documentsParam;
    this.unitScope = unitScopeParam.orElse(null);
    this.studentScope = studentScopeParam.orElse(null);
    this.enabled = enabledParam;
  }

  /** @param course cohorte
   * @param section sección opcional del desafío
   * @param learner alumno del turno
   * @param actor identidad del llamador
   * @param selected documentos elegidos, o {@code null} para todos
   * @return permitidos; {@code null} no restringe (apagado) */
  public Set<UUID> withoutClosedSections(
      UUID course, UUID section, UUID learner, CallerIdentity actor, Set<UUID> selected) {
    if (!enabled || studentScope == null) {
      return selected;
    }
    Set<UUID> closed = studentScope.closedDocuments(course, learner, actor);
    if (closed.isEmpty()) {
      return selected;
    }
    Set<UUID> base = selected != null ? selected : activeIds(course, section);
    return base.stream().filter(id -> !closed.contains(id)).collect(Collectors.toUnmodifiableSet());
  }

  private Set<UUID> activeIds(UUID course, UUID section) {
    Optional<Set<UUID>> allowed = unitScope != null && section != null
        ? unitScope.documentsFor(course, section) : Optional.empty();
    return documents.findActiveByCourse(course).stream()
        .map(document -> document.id())
        .filter(id -> allowed.isEmpty() || allowed.get().contains(id))
        .collect(Collectors.toUnmodifiableSet());
  }
}
