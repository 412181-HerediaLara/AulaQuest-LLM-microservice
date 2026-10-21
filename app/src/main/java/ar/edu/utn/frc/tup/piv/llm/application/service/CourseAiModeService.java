package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiEnabledPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Traduce {@code ai_enabled} de la cohorte al modo de los selectores.
 * Sin dato o ante una falla resuelve {@code UNKNOWN}: no habilita gasto.
 * Transitorio para demos: las cohortes de {@code llm.demo.force-ai-cohorts}
 * ({@code *} = todas) resuelven {@code AI_ENABLED} sin consultar a Courses. */
@Service
public class CourseAiModeService implements CourseAiModePort {
  /** Valor de la lista de demo que fuerza IA en todas las cohortes. */
  private static final String ALL_COHORTS = "*";

  /** Aviso de las cohortes forzadas y de los ids que no son UUID. */
  private static final Logger LOG = LoggerFactory.getLogger(CourseAiModeService.class);

  /** Fuente del dato {@code ai_enabled} (Courses, por Gateway). */
  private final CourseAiEnabledPort courseAiEnabled;

  /** Cohortes que se tratan como con IA sin consultar a Courses. */
  private final Set<UUID> forcedAiCohorts;

  /** Si todas las cohortes se tratan como con IA ({@code *}). */
  private final boolean allCohortsForced;

  /** @param courseAiEnabledParam fuente del indicador de IA de la cohorte */
  public CourseAiModeService(CourseAiEnabledPort courseAiEnabledParam) {
    this(courseAiEnabledParam, "");
  }

  /** @param courseAiEnabledParam fuente del indicador de IA de la cohorte
   * @param forcedParam ids separados por coma, {@code *} para todas;
   *     vacío no fuerza ninguna */
  @Autowired
  public CourseAiModeService(
      CourseAiEnabledPort courseAiEnabledParam,
      @Value("${llm.demo.force-ai-cohorts:}") String forcedParam) {
    this.courseAiEnabled = courseAiEnabledParam;
    this.allCohortsForced = forcedParam != null && ALL_COHORTS.equals(forcedParam.trim());
    this.forcedAiCohorts = allCohortsForced ? Set.of() : parseCohorts(forcedParam);
    if (allCohortsForced) {
      LOG.warn("Modo demo: todas las cohortes se tratan como con IA sin consultar a Courses");
    }
  }

  /** {@inheritDoc} */
  @Override
  public CourseAiMode modeOf(UUID courseCohortId) {
    if (courseCohortId == null) {
      return CourseAiMode.UNKNOWN;
    }
    if (forcesAi(courseCohortId)) {
      return CourseAiMode.AI_ENABLED;
    }
    try {
      return CourseAiMode.fromEnabled(courseAiEnabled.findAiEnabled(courseCohortId));
    } catch (RuntimeException exception) {
      return CourseAiMode.UNKNOWN;
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean forcesAi(UUID courseCohortId) {
    return courseCohortId != null
        && (allCohortsForced || forcedAiCohorts.contains(courseCohortId));
  }

  /** @param raw ids separados por coma; los que no son UUID se ignoran
   * @return cohortes forzadas, inmutable */
  private static Set<UUID> parseCohorts(String raw) {
    if (raw == null || raw.isBlank()) {
      return Set.of();
    }
    Set<UUID> cohorts = new HashSet<>();
    for (String part : raw.split(",")) {
      String candidate = part.trim();
      if (!candidate.isEmpty()) {
        try {
          cohorts.add(UUID.fromString(candidate));
        } catch (IllegalArgumentException invalid) {
          LOG.warn("llm.demo.force-ai-cohorts: se ignora un id que no es UUID [valor={}]", candidate);
        }
      }
    }
    if (!cohorts.isEmpty()) {
      LOG.warn("Modo demo: {} cohorte(s) se tratan como con IA sin consultar a Courses: {}",
          cohorts.size(), cohorts);
    }
    return Set.copyOf(cohorts);
  }
}
