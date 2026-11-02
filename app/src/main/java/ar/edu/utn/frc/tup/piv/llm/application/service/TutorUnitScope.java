package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseSectionsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseUnits;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PublicSections;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Resuelve el alcance de documentos por unidad para las interacciones y bienvenida
 * del tutor (HU 11990). Consulta a Cursos para obtener la estructura de secciones
 * con una caché acotada por cohorte; si el flag está apagado, la sección es nula o
 * desconocida, o ocurre un error, devuelve vacío para que el tutor consulte todo
 * el curso sin fallar con 5xx. */
@Component
public class TutorUnitScope {

  /** Logger de diagnóstico. */
  private static final Logger LOG = LoggerFactory.getLogger(TutorUnitScope.class);

  /** Tope de cohortes en caché antes de purgar las vencidas. */
  private static final int MAX_CACHED_COHORTS = 10_000;

  /** Vigencia máxima de una falla de Cursos. */
  private static final Duration FAILURE_TTL = Duration.ofSeconds(10);

  /** Estructura de secciones de Cursos. */
  private final CourseSectionsPort courses;

  /** Filtro de documentos por sección. */
  private final MaterialSectionPort materials;

  /** Flag de activación del alcance por unidad. */
  private final boolean enabled;

  /** Vigencia de las secciones de una cohorte en caché. */
  private final Duration ttl;

  /** Reloj para vencimiento de caché. */
  private final Clock clock;

  /** Secciones por cohorte con su vencimiento. */
  private final Map<UUID, Cached> cache = new ConcurrentHashMap<>();

  /** Lecturas a Cursos en curso por cohorte: los pedidos simultáneos esperan la
   * misma en lugar de repetirla. */
  private final Map<UUID, CompletableFuture<List<PublicSections.Section>>> inFlight =
      new ConcurrentHashMap<>();

  /**
   * @param coursesParam estructura de secciones de Cursos
   * @param materialsParam filtro de documentos por sección
   * @param enabledParam si el alcance por unidad está encendido
   * @param ttlSeconds vigencia de la caché en segundos
   */
  @Autowired
  public TutorUnitScope(
      CourseSectionsPort coursesParam,
      MaterialSectionPort materialsParam,
      @Value("${llm.rag.unit-scope.enabled:false}") boolean enabledParam,
      @Value("${llm.rag.unit-scope.sections-cache-ttl-seconds:60}") long ttlSeconds) {
    this(coursesParam, materialsParam, enabledParam, Duration.ofSeconds(ttlSeconds), Clock.systemUTC());
  }

  /**
   * @param coursesParam estructura de secciones de Cursos
   * @param materialsParam filtro de documentos por sección
   * @param enabledParam si el alcance por unidad está encendido
   * @param ttlParam vigencia de la caché
   * @param clockParam reloj para vencimientos
   */
  public TutorUnitScope(
      CourseSectionsPort coursesParam,
      MaterialSectionPort materialsParam,
      boolean enabledParam,
      Duration ttlParam,
      Clock clockParam) {
    this.courses = Objects.requireNonNull(coursesParam, "courses es obligatorio");
    this.materials = Objects.requireNonNull(materialsParam, "materials es obligatorio");
    this.enabled = enabledParam;
    this.clock = Objects.requireNonNull(clockParam, "clock es obligatorio");
    this.ttl = Objects.requireNonNull(ttlParam, "ttl es obligatorio");
    if (ttl.isZero() || ttl.isNegative()) {
      throw new IllegalArgumentException(
          "llm.rag.unit-scope.sections-cache-ttl-seconds debe ser >= 1: " + ttl);
    }
  }

  /**
   * Resuelve los documentos permitidos para la cohorte y la sección del desafío.
   *
   * @param courseCohortId cohorte consultada
   * @param courseSectionId sección de Cursos donde está el desafío
   * @return documentos permitidos, o vacío si el flag está apagado, si la
   *     sección es nula o desconocida, o ante cualquier error
   */
  public Optional<Set<UUID>> documentsFor(UUID courseCohortId, UUID courseSectionId) {
    if (!enabled || courseCohortId == null || courseSectionId == null) {
      return Optional.empty();
    }
    try {
      List<PublicSections.Section> sections = cohortSections(courseCohortId);
      Optional<Set<UUID>> unitSections = CourseUnits.sectionsUpToUnitOf(sections, courseSectionId);
      if (unitSections.isEmpty()) {
        LOG.info(
            "Sin alcance por unidad para la cohorte {} y la sección {}: se usa todo el curso",
            courseCohortId,
            courseSectionId);
        return Optional.empty();
      }
      return Optional.of(materials.unitScopeDocuments(courseCohortId, unitSections.get()));
    } catch (RuntimeException failure) {
      LOG.warn(
          "No se pudo resolver el alcance de documentos por unidad para la cohorte {}: {}",
          courseCohortId,
          failure.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  /** Clasificación de documentos propios y anteriores dentro del alcance.
   * @param own documentos de la unidad actual
   * @param earlier documentos de unidades anteriores */
  public record Classification(Set<UUID> own, Set<UUID> earlier) { }

  /** Clasifica los documentos activos según las secciones de la unidad.
   * @param courseCohortId cohorte consultada
   * @param courseSectionId sección del desafío
   * @return clasificación, o vacío si no se puede resolver */
  public Optional<Classification> classifyDocuments(UUID courseCohortId, UUID courseSectionId) {
    if (!enabled || courseCohortId == null || courseSectionId == null) {
      return Optional.empty();
    }
    try {
      List<PublicSections.Section> sections = cohortSections(courseCohortId);
      Optional<Set<UUID>> ownSections = CourseUnits.sectionsOfUnit(sections, courseSectionId);
      Optional<Set<UUID>> scopeSections = CourseUnits.sectionsUpToUnitOf(sections, courseSectionId);
      if (ownSections.isEmpty() || scopeSections.isEmpty()) {
        return Optional.empty();
      }
      Set<UUID> own = new HashSet<>();
      Set<UUID> earlier = new HashSet<>();
      for (var link : materials.documentSections(courseCohortId)) {
        if (link.sectionId() != null && ownSections.get().contains(link.sectionId())) {
          own.add(link.documentId());
        } else if (link.sectionId() != null && scopeSections.get().contains(link.sectionId())) {
          earlier.add(link.documentId());
        }
      }
      earlier.removeAll(own);
      return Optional.of(new Classification(Set.copyOf(own), Set.copyOf(earlier)));
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo clasificar el material de la cohorte {}: {}",
          courseCohortId, failure.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  private List<PublicSections.Section> cohortSections(UUID courseCohortId) {
    Instant now = clock.instant();
    Cached cached = cache.get(courseCohortId);
    if (cached != null && now.isBefore(cached.expiresAt())) {
      return cached.sections();
    }
    CompletableFuture<List<PublicSections.Section>> mine = new CompletableFuture<>();
    CompletableFuture<List<PublicSections.Section>> running =
        inFlight.putIfAbsent(courseCohortId, mine);
    if (running != null) {
      return running.join();
    }
    try {
      List<PublicSections.Section> sections = load(courseCohortId, now);
      mine.complete(sections);
      return sections;
    } finally {
      // Si load cortó con una excepción, los que esperaban no quedan colgados.
      mine.completeExceptionally(new IllegalStateException("lectura de secciones interrumpida"));
      inFlight.remove(courseCohortId, mine);
    }
  }

  // Lee de Cursos y guarda el resultado; una falla se recuerda por poco tiempo.
  private List<PublicSections.Section> load(UUID courseCohortId, Instant now) {
    List<PublicSections.Section> sections;
    Duration cacheTtl = ttl;
    try {
      sections = courses.sections(courseCohortId);
      if (sections == null) {
        cacheTtl = ttl.compareTo(FAILURE_TTL) < 0 ? ttl : FAILURE_TTL;
        sections = List.of();
      }
    } catch (RuntimeException unavailable) {
      LOG.warn(
          "No se pudieron leer las secciones de la cohorte {} en Cursos: {}",
          courseCohortId,
          unavailable.getClass().getSimpleName());
      sections = List.of();
      cacheTtl = ttl.compareTo(FAILURE_TTL) < 0 ? ttl : FAILURE_TTL;
    }
    cache.put(courseCohortId, new Cached(sections, now.plus(cacheTtl)));
    evictIfNeeded(now);
    return sections;
  }

  /** @return cantidad de cohortes cacheadas */
  int cacheSize() {
    return cache.size();
  }

  private void evictIfNeeded(Instant now) {
    if (cache.size() <= MAX_CACHED_COHORTS) {
      return;
    }
    cache.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expiresAt()));
    int excess = cache.size() - MAX_CACHED_COHORTS;
    if (excess > 0) {
      cache.entrySet().stream()
          .sorted(Comparator.comparing(entry -> entry.getValue().expiresAt()))
          .limit(excess)
          .map(Map.Entry::getKey)
          .toList()
          .forEach(cache::remove);
    }
  }

  private record Cached(List<PublicSections.Section> sections, Instant expiresAt) { }
}
