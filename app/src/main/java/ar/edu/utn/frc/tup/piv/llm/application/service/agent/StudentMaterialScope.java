package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseSectionsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.StudentSections;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Material que un alumno tiene disponible para ver en su curso, para el chat
 * del agente con ese alumno: las secciones disponibles según Cursos (fechas,
 * grupos y visibilidad), sus unidades y los documentos indexados de esas
 * secciones. La estructura del curso se cachea unos segundos; si Cursos no
 * responde, el alumno queda sin material (cerrado ante fallas) y el agente
 * contesta sin él. */
@Service
public class StudentMaterialScope {
  /** Registro de diagnóstico; nunca incluye datos del alumno. */
  private static final Logger LOG = LoggerFactory.getLogger(StudentMaterialScope.class);
  /** Tope de cohortes en caché antes de purgar las vencidas. */
  private static final int MAX_CACHED_COHORTS = 10_000;

  /** Estructura de secciones y restricciones en Cursos. */
  private final CourseSectionsPort courses;
  /** Grupos de cada alumno, de los participantes de Cursos. */
  private final CourseRosterPort roster;
  /** Sección de cada material y documentos por sección. */
  private final MaterialSectionPort materials;
  /** Reloj de la caché y de las fechas de las restricciones. */
  private final Clock clock;
  /** Vigencia de la estructura de una cohorte. */
  private final Duration ttl;
  /** Estructura por cohorte, con su vencimiento. */
  private final Map<UUID, Cached> cache = new ConcurrentHashMap<>();

  /** @param coursesParam estructura de secciones en Cursos
   * @param rosterParam participantes de Cursos
   * @param materialsParam sección de cada material
   * @param ttlSeconds vigencia de la caché, en segundos */
  @Autowired
  public StudentMaterialScope(CourseSectionsPort coursesParam, CourseRosterPort rosterParam,
      MaterialSectionPort materialsParam,
      @Value("${llm.agent.public-sections-cache-ttl-seconds:60}") long ttlSeconds) {
    this(coursesParam, rosterParam, materialsParam, Duration.ofSeconds(ttlSeconds), Clock.systemUTC());
  }

  /** @param coursesParam estructura de secciones en Cursos
   * @param rosterParam participantes de Cursos
   * @param materialsParam sección de cada material
   * @param ttlParam vigencia de la caché (positiva)
   * @param clockParam reloj */
  public StudentMaterialScope(CourseSectionsPort coursesParam, CourseRosterPort rosterParam,
      MaterialSectionPort materialsParam, Duration ttlParam, Clock clockParam) {
    this.courses = coursesParam;
    this.roster = rosterParam;
    this.materials = materialsParam;
    this.clock = Objects.requireNonNull(clockParam, "clock es obligatorio");
    this.ttl = Objects.requireNonNull(ttlParam, "ttl es obligatorio");
    if (ttl.isZero() || ttl.isNegative()) {
      throw new IllegalArgumentException("llm.agent.public-sections-cache-ttl-seconds debe ser >= 1: " + ttl);
    }
  }

  /** @param documents documentos que el alumno puede consultar
   * @param units unidades disponibles y bloqueadas
   * @param unitOfDocument título de la unidad de cada documento que tiene una */
  public record Scope(Set<UUID> documents, StudentSections.Units units, Map<UUID, String> unitOfDocument) {
    /** Sin material: Cursos no respondió o el curso no tiene nada disponible. */
    public static final Scope NONE = new Scope(Set.of(), StudentSections.Units.NONE, Map.of());

    /** Copia defensiva. */
    public Scope {
      documents = Set.copyOf(documents);
      unitOfDocument = Map.copyOf(unitOfDocument);
    }
  }

  /** @param courseCohortId cohorte
   * @param studentId alumno
   * @param caller identidad del llamador, para la trazabilidad hacia Cursos
   * @return el material que el alumno tiene disponible para ver */
  public Scope of(UUID courseCohortId, UUID studentId, CallerIdentity caller) {
    Instant now = clock.instant();
    CourseSectionsPort.Structure structure = structure(courseCohortId, now);
    if (structure == null) {
      return Scope.NONE;
    }
    Set<UUID> available = StudentSections.available(
        structure.sections(), structure.restrictions(), groups(courseCohortId, studentId, caller), now);
    StudentSections.Units units = StudentSections.units(structure.sections(), structure.restrictions(), available);
    Set<UUID> documents = materials.studentDocuments(courseCohortId, available);
    return new Scope(documents, units, unitOfDocument(courseCohortId, documents, units));
  }

  /** Documentos de secciones que el alumno no tiene disponibles. Excluye solo
   * lo que Cursos deja cerrado; sin Cursos, toda sección cuenta como cerrada.
   * @param courseCohortId cohorte
   * @param studentId alumno
   * @param caller identidad del llamador, para la trazabilidad hacia Cursos
   * @return documentos activos que el alumno no debe recibir */
  public Set<UUID> closedDocuments(UUID courseCohortId, UUID studentId, CallerIdentity caller) {
    Instant now = clock.instant();
    CourseSectionsPort.Structure structure = structure(courseCohortId, now);
    if (structure == null) {
      // Cerrado ante fallas: el alumno no recibe material de ninguna sección
      // conocida mientras Cursos no responda.
      LOG.warn("Sin secciones de Cursos para la cohorte {}: el tutor excluye todo el material con sección",
          courseCohortId);
      return materials.closedDocuments(courseCohortId, Set.of());
    }
    Set<UUID> available = StudentSections.available(
        structure.sections(), structure.restrictions(), groups(courseCohortId, studentId, caller), now);
    return materials.closedDocuments(courseCohortId, available);
  }

  private Set<UUID> groups(UUID courseCohortId, UUID studentId, CallerIdentity caller) {
    try {
      return roster.groupsOf(courseCohortId, studentId, caller);
    } catch (RuntimeException unavailable) {
      // Sin grupos: las secciones restringidas por grupo le quedan cerradas.
      LOG.warn("No se pudieron leer los grupos del alumno en la cohorte {}: {}",
          courseCohortId, unavailable.getMessage());
      return Set.of();
    }
  }

  private Map<UUID, String> unitOfDocument(
      UUID courseCohortId, Set<UUID> documents, StudentSections.Units units) {
    if (documents.isEmpty()) {
      return Map.of();
    }
    Map<UUID, String> byDocument = new HashMap<>();
    List<MaterialSectionPort.DocumentSection> links = materials.documentSections(courseCohortId);
    for (MaterialSectionPort.DocumentSection link : links) {
      StudentSections.Unit unit = link.sectionId() == null ? null : units.unitOfSection().get(link.sectionId());
      if (documents.contains(link.documentId()) && unit != null && unit.title() != null) {
        byDocument.putIfAbsent(link.documentId(), unit.title());
      }
    }
    return byDocument;
  }

  private CourseSectionsPort.Structure structure(UUID courseCohortId, Instant now) {
    Cached cached = cache.get(courseCohortId);
    if (cached != null && now.isBefore(cached.expiresAt())) {
      return cached.structure();
    }
    CourseSectionsPort.Structure structure;
    try {
      structure = courses.structure(courseCohortId);
    } catch (RuntimeException unavailable) {
      // Cerrado ante fallas, y sin cachear: el próximo mensaje vuelve a probar.
      LOG.warn("No se pudieron leer las secciones de la cohorte {} en Cursos: {}",
          courseCohortId, unavailable.getMessage());
      return null;
    }
    cache.put(courseCohortId, new Cached(structure, now.plus(ttl)));
    evictIfNeeded(now);
    return structure;
  }

  private void evictIfNeeded(Instant now) {
    if (cache.size() <= MAX_CACHED_COHORTS) {
      return;
    }
    cache.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expiresAt()));
    while (cache.size() > MAX_CACHED_COHORTS) {
      cache.entrySet().stream()
          .min((left, right) -> left.getValue().expiresAt().compareTo(right.getValue().expiresAt()))
          .map(Map.Entry::getKey)
          .ifPresent(cache::remove);
    }
  }

  /** @param structure secciones y restricciones de la cohorte
   * @param expiresAt vencimiento */
  private record Cached(CourseSectionsPort.Structure structure, Instant expiresAt) { }
}
