package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseSectionsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PublicSections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Completa la sección de Cursos del material que se indexó antes de V180:
 * hasta tenerla, el agente no lo cita en lugares públicos. Pregunta a Cursos
 * por el lote de actividades de cada cohorte; lo que Cursos no devuelve (links
 * o videos) queda sin sección hasta que se vuelva a publicar, así que en cada
 * corrida se procesa un lote acotado de cohortes y no todas. */
@Component
@ConditionalOnProperty(prefix = "llm.agent.section-backfill", name = "enabled", havingValue = "true")
public class MaterialSectionBackfillWorker {
  /** Registro de diagnóstico. */
  private static final Logger LOG = LoggerFactory.getLogger(MaterialSectionBackfillWorker.class);
  /** Tope por defecto de cohortes por corrida. */
  static final int DEFAULT_MAX_COHORTS_PER_RUN = 50;

  /** Estructura y actividades de Cursos. */
  private final CourseSectionsPort courses;
  /** Sección de cada material. */
  private final MaterialSectionPort materials;
  /** Tope de cohortes que se recorren en una corrida. */
  private final int maxCohortsPerRun;

  /** @param coursesParam estructura y actividades de Cursos
   * @param materialsParam sección de cada material
   * @param maxCohortsParam tope de cohortes por corrida (>= 1) */
  @Autowired
  public MaterialSectionBackfillWorker(CourseSectionsPort coursesParam, MaterialSectionPort materialsParam,
      @Value("${llm.agent.section-backfill.max-cohorts-per-run:50}") int maxCohortsParam) {
    this.courses = coursesParam;
    this.materials = materialsParam;
    this.maxCohortsPerRun = Math.max(1, maxCohortsParam);
  }

  /** @param coursesParam estructura y actividades de Cursos
   * @param materialsParam sección de cada material */
  public MaterialSectionBackfillWorker(CourseSectionsPort coursesParam, MaterialSectionPort materialsParam) {
    this(coursesParam, materialsParam, DEFAULT_MAX_COHORTS_PER_RUN);
  }

  /** Recorre un lote acotado de las cohortes con material sin sección conocida. */
  @Scheduled(
      initialDelayString = "${llm.agent.section-backfill.initial-delay-ms:60000}",
      fixedDelayString = "${llm.agent.section-backfill.interval-ms:21600000}")
  public void run() {
    List<UUID> pending = materials.cohortsWithUnknownSections();
    List<UUID> batch = pending.stream().limit(maxCohortsPerRun).toList();
    for (UUID cohort : batch) {
      try {
        backfill(cohort);
      } catch (RuntimeException failure) {
        LOG.warn("No se pudo completar la sección del material de la cohorte {}: {}",
            cohort, failure.getMessage());
      }
    }
    if (pending.size() > batch.size()) {
      LOG.info("Backfill de secciones: {} cohortes procesadas, {} quedan para la próxima corrida",
          batch.size(), pending.size() - batch.size());
    }
  }

  /** @param cohort cohorte a completar
   * @return cantidad de materiales completados */
  int backfill(UUID cohort) {
    List<String> pending = materials.materialsWithoutSection(cohort);
    if (pending.isEmpty()) {
      return 0;
    }
    List<UUID> sections = courses.structure(cohort).sections().stream().map(PublicSections.Section::id).toList();
    Map<String, UUID> bySection = sections.isEmpty() ? Map.of() : courses.materialSections(cohort, sections);
    int done = 0;
    for (String contentId : pending) {
      UUID section = bySection.get(contentId);
      if (section != null) {
        materials.put(cohort, contentId, section);
        done++;
      }
    }
    LOG.info("Sección completada para {} de {} materiales de la cohorte {}", done, pending.size(), cohort);
    return done;
  }
}
