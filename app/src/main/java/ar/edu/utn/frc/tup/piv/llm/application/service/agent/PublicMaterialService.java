package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseSectionsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PublicSections;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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

/** Documentos que el agente puede citar en un lugar público (canal del curso o
 * foro): los de secciones abiertas para todo el curso, el material sin sección
 * y lo subido directo a llm. Consulta a Cursos con una caché corta; si Cursos
 * no responde, ninguna sección cuenta como abierta. */
@Service
public class PublicMaterialService {
  /** Registro de diagnóstico. */
  private static final Logger LOG = LoggerFactory.getLogger(PublicMaterialService.class);
  /** Tope de cohortes en caché antes de purgar las vencidas. */
  private static final int MAX_CACHED_COHORTS = 10_000;

  /** Estructura de secciones en Cursos. */
  private final CourseSectionsPort courses;
  /** Sección de cada material y filtro de documentos. */
  private final MaterialSectionPort materials;
  /** Reloj para la caché y para las fechas de las restricciones. */
  private final Clock clock;
  /** Vigencia de las secciones abiertas de una cohorte. */
  private final Duration ttl;
  /** Secciones abiertas por cohorte, con su vencimiento. */
  private final Map<UUID, Cached> cache = new ConcurrentHashMap<>();

  /** @param coursesParam estructura de secciones en Cursos
   * @param materialsParam sección de cada material
   * @param ttlSeconds vigencia de la caché, en segundos */
  @Autowired
  public PublicMaterialService(
      CourseSectionsPort coursesParam,
      MaterialSectionPort materialsParam,
      @Value("${llm.agent.public-sections-cache-ttl-seconds:60}") long ttlSeconds) {
    this(coursesParam, materialsParam, Duration.ofSeconds(ttlSeconds), Clock.systemUTC());
  }

  /** @param coursesParam estructura de secciones en Cursos
   * @param materialsParam sección de cada material
   * @param ttlParam vigencia de la caché (positiva)
   * @param clockParam reloj */
  public PublicMaterialService(
      CourseSectionsPort coursesParam, MaterialSectionPort materialsParam, Duration ttlParam, Clock clockParam) {
    this.courses = coursesParam;
    this.materials = materialsParam;
    this.clock = Objects.requireNonNull(clockParam, "clock es obligatorio");
    this.ttl = Objects.requireNonNull(ttlParam, "ttl es obligatorio");
    if (ttl.isZero() || ttl.isNegative()) {
      throw new IllegalArgumentException("llm.agent.public-sections-cache-ttl-seconds debe ser >= 1: " + ttl);
    }
  }

  /** @param courseCohortId cohorte
   * @return documentos activos que el agente puede citar en público */
  public Set<UUID> documentsFor(UUID courseCohortId) {
    return materials.publicDocuments(courseCohortId, openSections(courseCohortId));
  }

  /** Documentos de secciones cerradas: se usa donde no hay un alumno concreto
   * (el generador del docente), así que solo cuentan las ventanas de fecha.
   * Si Cursos no responde, ninguna sección cuenta como abierta.
   * @param courseCohortId cohorte
   * @return documentos activos que no deben usarse */
  public Set<UUID> closedDocumentsFor(UUID courseCohortId) {
    return materials.closedDocuments(courseCohortId, openSections(courseCohortId));
  }

  private Set<UUID> openSections(UUID courseCohortId) {
    Instant now = clock.instant();
    Cached cached = cache.get(courseCohortId);
    if (cached != null && now.isBefore(cached.expiresAt())) {
      return cached.sections();
    }
    Set<UUID> open;
    try {
      var structure = courses.structure(courseCohortId);
      open = PublicSections.open(structure.sections(), structure.restrictions(), now);
    } catch (RuntimeException unavailable) {
      // Cerrado ante fallas: sin Cursos solo queda el material sin sección.
      LOG.warn("No se pudieron leer las secciones de la cohorte {} en Cursos: {}",
          courseCohortId, unavailable.getMessage());
      open = Set.of();
    }
    cache.put(courseCohortId, new Cached(open, now.plus(ttl)));
    evictIfNeeded(now);
    return open;
  }

  /** Mantiene la caché acotada: primero descarta las vencidas y, si aun así
   * supera el tope, quita la de vencimiento más lejano.
   * @param now instante de la evaluación */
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

  /** @param sections secciones abiertas
   * @param expiresAt vencimiento */
  private record Cached(Set<UUID> sections, Instant expiresAt) { }
}
