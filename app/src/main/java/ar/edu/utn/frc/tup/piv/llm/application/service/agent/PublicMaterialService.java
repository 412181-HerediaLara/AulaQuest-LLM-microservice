package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseSectionsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PublicSections;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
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
  /** Documentos excluidos del generador por cohorte, con su vencimiento. */
  private final Map<UUID, CachedIds> closedCache = new ConcurrentHashMap<>();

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

  /** Documentos que el generador del docente no debe usar: los de secciones
   * cuya ventana ya terminó o todavía no empezó (V259, decisión D2). Una
   * sección oculta o de grupo sigue disponible. Si Cursos no responde no se
   * excluye nada más que lo que cierren las ventanas por evento, a diferencia
   * del tutor. El resultado se cachea lo mismo que las secciones.
   * @param courseCohortId cohorte
   * @return documentos activos de secciones con la ventana cerrada */
  public Set<UUID> closedDocumentsFor(UUID courseCohortId) {
    Instant now = clock.instant();
    Cached cached = sections(courseCohortId, now);
    if (cached.unavailable()) {
      return materials.closedDocumentsByWindow(courseCohortId, now);
    }
    CachedIds closed = closedCache.get(courseCohortId);
    if (closed != null && now.isBefore(closed.expiresAt())) {
      return closed.ids();
    }
    Set<UUID> ids = new HashSet<>(materials.closedDocuments(courseCohortId, cached.notExpired()));
    ids.addAll(materials.closedDocumentsByWindow(courseCohortId, now));
    Set<UUID> result = Set.copyOf(ids);
    closedCache.put(courseCohortId, new CachedIds(result, now.plus(ttl)));
    return result;
  }

  private Set<UUID> openSections(UUID courseCohortId) {
    return sections(courseCohortId, clock.instant()).sections();
  }

  private Cached sections(UUID courseCohortId, Instant now) {
    Cached cached = cache.get(courseCohortId);
    if (cached != null && now.isBefore(cached.expiresAt())) {
      return cached;
    }
    Cached fresh;
    try {
      var structure = courses.structure(courseCohortId);
      Set<UUID> expired = PublicSections.expired(structure.sections(), structure.restrictions(), now);
      Set<UUID> notExpired = new HashSet<>();
      for (PublicSections.Section section : structure.sections()) {
        if (!expired.contains(section.id())) {
          notExpired.add(section.id());
        }
      }
      fresh = new Cached(PublicSections.open(structure.sections(), structure.restrictions(), now),
          Set.copyOf(notExpired), false, now.plus(ttl));
    } catch (RuntimeException unavailable) {
      // Cerrado ante fallas para el agente: sin Cursos solo queda el material
      // sin sección. El generador, en cambio, no excluye nada (ver
      // closedDocumentsFor).
      LOG.warn("No se pudieron leer las secciones de la cohorte {} en Cursos: {}",
          courseCohortId, unavailable.getMessage());
      fresh = new Cached(Set.of(), Set.of(), true, now.plus(ttl));
    }
    cache.put(courseCohortId, fresh);
    evictIfNeeded(now);
    return fresh;
  }

  /** Mantiene la caché acotada: primero descarta las vencidas y, si aun así
   * supera el tope, quita la de vencimiento más lejano.
   * @param now instante de la evaluación */
  private void evictIfNeeded(Instant now) {
    if (cache.size() <= MAX_CACHED_COHORTS) {
      return;
    }
    cache.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expiresAt()));
    closedCache.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expiresAt()));
    while (cache.size() > MAX_CACHED_COHORTS) {
      cache.entrySet().stream()
          .min((left, right) -> left.getValue().expiresAt().compareTo(right.getValue().expiresAt()))
          .map(Map.Entry::getKey)
          .ifPresent(cache::remove);
    }
  }

  /** @param sections secciones abiertas para todo el curso
   * @param notExpired secciones conocidas cuya ventana de fechas no terminó
   * @param unavailable si Cursos no respondió y los conjuntos están vacíos
   * @param expiresAt vencimiento */
  private record Cached(Set<UUID> sections, Set<UUID> notExpired, boolean unavailable, Instant expiresAt) { }

  /** @param ids documentos excluidos del generador
   * @param expiresAt vencimiento */
  private record CachedIds(Set<UUID> ids, Instant expiresAt) { }
}
