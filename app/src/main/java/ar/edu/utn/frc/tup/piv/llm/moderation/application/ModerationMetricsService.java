package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Servicio de métricas estadísticas agregadas de moderación (LLM-S13-H02 / T3 /
 * CA3). Calcula indicadores operativos garantizando que los conteos no dependan
 * del texto purgado y permanezcan 100% idénticos antes y después de la
 * ejecución de purgas GDPR. */
@Service
public class ModerationMetricsService {

  /** Nombre del contador de moderaciones aprobadas sin IA en cursos sin IA. */
  public static final String UNVERIFIED_NO_AI_COUNTER = "llm.moderation.no_ai.unverified";
  /** Aprobadas sin IA en cursos con IA porque la IA no estuvo (sin cuota o
   * reintentos agotados): aparte, para no mezclarlas con los cursos sin IA. */
  public static final String UNVERIFIED_OUTAGE_COUNTER = "llm.moderation.outage.unverified";
  /** Tag del id de cohorte en el contador. */
  public static final String COURSE_COHORT_ID_TAG = "course_cohort_id";

  /** Capacidad inicial de la cláusula SQL de filtros. */
  private static final int INITIAL_WHERE_CLAUSE_CAPACITY = 160;

  /** Acceso JDBC directo para las consultas agregadas de métricas. */
  private final JdbcTemplate jdbcTemplate;
  /** Registro de métricas de Micrometer. */
  private final MeterRegistry meterRegistry;

  /** @param jdbcTemplateParam acceso JDBC directo para las consultas agregadas */
  public ModerationMetricsService(JdbcTemplate jdbcTemplateParam) {
    this(jdbcTemplateParam, null);
  }

  /** @param jdbcTemplateParam acceso JDBC directo para las consultas agregadas
   * @param meterRegistryParam registro de métricas de Micrometer */
  @Autowired
  public ModerationMetricsService(
      JdbcTemplate jdbcTemplateParam,
      @Autowired(required = false) MeterRegistry meterRegistryParam) {
    this.jdbcTemplate = jdbcTemplateParam;
    this.meterRegistry = meterRegistryParam;
  }

  /** Registra en Micrometer la aprobación determinista sin IA para un curso sin IA.
   * @param courseCohortId identificador de la cohorte */
  public void recordUnverifiedNoAi(String courseCohortId) {
    recordUnverifiedNoAi(this.meterRegistry, courseCohortId);
  }

  /** Registra en Micrometer la aprobación determinista sin IA para un curso sin IA.
   * @param registry registro de métricas de Micrometer; null no hace nada
   * @param courseCohortId identificador de la cohorte */
  public static void recordUnverifiedNoAi(MeterRegistry registry, String courseCohortId) {
    increment(registry, UNVERIFIED_NO_AI_COUNTER,
        "Moderation decisions allowed without AI verification on courses without AI", courseCohortId);
  }

  /** Aprobación determinista en un curso con IA porque la IA no estuvo.
   * @param courseCohortId identificador de la cohorte */
  public void recordUnverifiedOutage(String courseCohortId) {
    recordUnverifiedOutage(this.meterRegistry, courseCohortId);
  }

  /** Aprobación determinista en un curso con IA porque la IA no estuvo.
   * @param registry registro de métricas de Micrometer; null no hace nada
   * @param courseCohortId identificador de la cohorte */
  public static void recordUnverifiedOutage(MeterRegistry registry, String courseCohortId) {
    increment(registry, UNVERIFIED_OUTAGE_COUNTER,
        "Moderation decisions allowed without AI verification because the AI was out", courseCohortId);
  }

  private static void increment(
      MeterRegistry registry, String name, String description, String courseCohortId) {
    if (registry == null) {
      return;
    }
    org.slf4j.LoggerFactory.getLogger(ModerationMetricsService.class).debug(
        "Moderation aggregate {} for cohort {}", name, LogSafe.value(courseCohortId));
    Runnable increment = () -> Counter.builder(name)
        .description(description)
        .tag(COURSE_COHORT_ID_TAG, "all")
        .register(registry)
        .increment();
    if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
      org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
          new org.springframework.transaction.support.TransactionSynchronization() {
            @Override
            public void afterCommit() {
              increment.run();
            }
          });
    } else {
      increment.run();
    }
  }

  /** No pensado para extensión.
   * @param courseId id de curso/cohorte a analizar
   * @return las métricas agregadas del curso, sobre todo su historial */
  @Transactional(readOnly = true)
  public ModerationMetricsSummary getCourseMetrics(String courseId) {
    return calculateMetrics(courseId, null, null);
  }

  /** No pensado para extensión.
   * @param courseId id de curso/cohorte a analizar
   * @param year año calendario a filtrar
   * @param month mes calendario a filtrar (1-12)
   * @return las métricas agregadas del curso, para el mes indicado */
  @Transactional(readOnly = true)
  public ModerationMetricsSummary getMonthlyCourseMetrics(String courseId, int year, int month) {
    return calculateMetrics(courseId, year, month);
  }

  /** No pensado para extensión.
   * @return las métricas agregadas de toda la plataforma, sin filtrar por curso */
  @Transactional(readOnly = true)
  public ModerationMetricsSummary getGlobalMetrics() {
    return calculateMetrics(null, null, null);
  }

  private ModerationMetricsSummary calculateMetrics(String courseId, Integer year, Integer month) {
    StringBuilder whereClause = new StringBuilder(INITIAL_WHERE_CLAUSE_CAPACITY).append(" WHERE 1=1 ");
    java.util.List<Object> params = new java.util.ArrayList<>();

    if (courseId != null && !courseId.isBlank()) {
      whereClause.append(" AND i.course_id = ? ");
      params.add(courseId.trim());
    }
    if (year != null && month != null) {
      whereClause.append(
          " AND EXTRACT(YEAR FROM i.created_at) = ? AND EXTRACT(MONTH FROM i.created_at) = ? ");
      params.add(year);
      params.add(month);
    }

    // 1. Total de incidentes
    String totalSql = "SELECT COUNT(*) FROM llm.moderation_incidents i " + whereClause;
    Long totalIncidentsLong = jdbcTemplate.queryForObject(totalSql, Long.class, params.toArray());
    long totalIncidents = totalIncidentsLong != null ? totalIncidentsLong : 0L;

    // 2. Desglose por motivo (reason_code)
    String reasonSql =
        "SELECT COALESCE(i.reason_code, 'UNKNOWN') AS reason, COUNT(*) AS cnt "
            + "FROM llm.moderation_incidents i "
            + whereClause
            + " GROUP BY i.reason_code";
    Map<String, Long> byReason = new HashMap<>();
    jdbcTemplate.query(
        reasonSql,
        (rs) -> {
          byReason.put(rs.getString("reason"), rs.getLong("cnt"));
        },
        params.toArray());

    // 3. Desglose por estado (status)
    String statusSql =
        "SELECT i.status, COUNT(*) AS cnt "
            + "FROM llm.moderation_incidents i "
            + whereClause
            + " GROUP BY i.status";
    Map<String, Long> byStatus = new HashMap<>();
    jdbcTemplate.query(
        statusSql,
        (rs) -> {
          byStatus.put(rs.getString("status"), rs.getLong("cnt"));
        },
        params.toArray());

    // 4. Apelaciones registradas sobre estos incidentes
    String appealsSql =
        "SELECT COUNT(*) FROM llm.moderation_appeals a "
            + "INNER JOIN llm.moderation_incidents i ON a.incident_id = i.id "
            + whereClause;
    Long appealsLong = jdbcTemplate.queryForObject(appealsSql, Long.class, params.toArray());
    long appealsCount = appealsLong != null ? appealsLong : 0L;

    // 5. Resoluciones docentes confirmadas vs revertidas
    String resolutionsSql =
        "SELECT r.resolution, COUNT(*) AS cnt "
            + "FROM llm.moderation_resolutions r "
            + "INNER JOIN llm.moderation_incidents i ON r.incident_id = i.id "
            + whereClause
            + " GROUP BY r.resolution";
    Map<String, Long> byResolution = new HashMap<>();
    jdbcTemplate.query(
        resolutionsSql,
        (rs) -> {
          byResolution.put(rs.getString("resolution"), rs.getLong("cnt"));
        },
        params.toArray());

    long confirmed = byResolution.getOrDefault("CONFIRMED", 0L);
    long reversed = byResolution.getOrDefault("REVERSED", 0L);
    long totalResolved = confirmed + reversed;

    double appealRate = totalIncidents > 0 ? (double) appealsCount / totalIncidents : 0.0;
    double reversalRate = totalResolved > 0 ? (double) reversed / totalResolved : 0.0;

    return new ModerationMetricsSummary(
        courseId,
        totalIncidents,
        byReason,
        byStatus,
        appealsCount,
        confirmed,
        reversed,
        appealRate,
        reversalRate);
  }

  public record ModerationMetricsSummary(
      String courseId,
      long totalIncidents,
      Map<String, Long> incidentsByReason,
      Map<String, Long> incidentsByStatus,
      long appealsCount,
      long confirmedResolutions,
      long reversedResolutions,
      double appealRate,
      double reversalRate) { }
}
