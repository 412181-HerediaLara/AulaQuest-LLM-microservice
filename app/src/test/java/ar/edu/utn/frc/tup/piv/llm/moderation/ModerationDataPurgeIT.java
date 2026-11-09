package ar.edu.utn.frc.tup.piv.llm.moderation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationEvidencePurgeJob;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationMetricsService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationPurgeService;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationIncident;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationDecisionJdbcRepository;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationIncidentEntity;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationRetentionPolicyEntity;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.SpringDataModerationAppealRepository;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.SpringDataModerationIncidentRepository;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.SpringDataModerationResolutionRepository;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.SpringDataModerationRetentionPolicyRepository;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Suite de integración para la verificación del ciclo de retención y purga (LLM-S13-H02 / T4).
 * Valida de punta a punta: - Creación de incidentes viejos (vencidos) y recientes (vigentes). -
 * Ejecución del servicio / job de purga programada. - Destrucción irreversible a NULL de los textos
 * de incidentes viejos. - Preservación intacta de los textos de incidentes recientes. -
 * Preservación idéntica de las métricas estadísticas agregadas.
 */
class ModerationDataPurgeIT {
  private static final UUID ORG = UUID.randomUUID();


  private InMemoryIncidentStore incidentStore;
  private InMemoryAppealStore appealStore;
  private InMemoryResolutionStore resolutionStore;
  private InMemoryDecisionStore decisionStore;

  private ModerationPurgeService purgeService;
  private ModerationEvidencePurgeJob purgeJob;
  private ModerationMetricsService metricsService;

  @BeforeEach
  void setUp() {
    incidentStore = new InMemoryIncidentStore();
    appealStore = new InMemoryAppealStore();
    resolutionStore = new InMemoryResolutionStore();
    decisionStore = new InMemoryDecisionStore();

    SpringDataModerationRetentionPolicyRepository policyRepository =
        mock(SpringDataModerationRetentionPolicyRepository.class);
    when(policyRepository.findByOrganizationIdAndIncidentType(ORG, "BLOCK_CONFIRMED"))
        .thenReturn(
            Optional.of(
                new ModerationRetentionPolicyEntity(
                    UUID.randomUUID(),
                    "BLOCK_CONFIRMED",
                    "DEFAULT",
                    30,
                    new ModerationRetentionPolicyEntity.Audit(OffsetDateTime.now(), "SYSTEM", 1L))));
    when(policyRepository.findByOrganizationIdAndIncidentType(ORG, "BLOCK_REVERSED"))
        .thenReturn(
            Optional.of(
                new ModerationRetentionPolicyEntity(
                    UUID.randomUUID(),
                    "BLOCK_REVERSED",
                    "DEFAULT",
                    90,
                    new ModerationRetentionPolicyEntity.Audit(OffsetDateTime.now(), "SYSTEM", 1L))));
    when(policyRepository.findByOrganizationIdAndIncidentType(ORG, "PENDING_REVIEW"))
        .thenReturn(
            Optional.of(
                new ModerationRetentionPolicyEntity(
                    UUID.randomUUID(),
                    "PENDING_REVIEW",
                    "DEFAULT",
                    90,
                    new ModerationRetentionPolicyEntity.Audit(OffsetDateTime.now(), "SYSTEM", 1L))));

    purgeService =
        new ModerationPurgeService(
            incidentStore.springDataRepository(),
            appealStore.springDataRepository(),
            resolutionStore.springDataRepository(),
            decisionStore.decisionJdbcRepository(),
            policyRepository);

    purgeJob = new ModerationEvidencePurgeJob(purgeService);

    JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    wireMetricsMock(jdbcTemplate);
    metricsService = new ModerationMetricsService(jdbcTemplate);
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  @DisplayName(
      "T4 & GDPR: Ciclo completo de retención, purga destructiva y preservación de métricas")
  void fullRetentionAndPurgeLifecycle() {
    OffsetDateTime now = OffsetDateTime.now();

    // 1. Crear incidente VIEJO (>30 días) confirmado
    UUID oldIncidentId = UUID.randomUUID();
    OffsetDateTime oldCreatedAt = now.minusDays(40);
    String oldSensitiveText = "Mensaje spam ofensivo viejo: comprar viagra en http://spam.xyz";
    ModerationIncident oldIncident =
        new ModerationIncident(
            oldIncidentId,
            new ModerationIncident.IncidentContext("msg-old-1", "user-100", "curso-42"),
            "CONFIRMED",
            "SPAM",
            oldSensitiveText,
            new ModerationIncident.Lifecycle(oldCreatedAt, null));
    incidentStore.save(oldIncident);
    appealStore.save(oldIncidentId, "Motivo de apelación libre con datos personales...");
    resolutionStore.save(oldIncidentId, "Resolución docente confirmando el bloqueo por spam");
    decisionStore.save("msg-old-1", oldIncidentId, oldSensitiveText, oldCreatedAt);

    // 2. Crear incidente RECIENTE (<30 días)
    UUID recentIncidentId = UUID.randomUUID();
    OffsetDateTime recentCreatedAt = now.minusDays(5);
    String recentSensitiveText = "Mensaje reciente bloqueado por lenguaje ofensivo";
    ModerationIncident recentIncident =
        new ModerationIncident(
            recentIncidentId,
            new ModerationIncident.IncidentContext("msg-rec-1", "user-101", "curso-42"),
            "CONFIRMED",
            "OFFENSIVE",
            recentSensitiveText,
            new ModerationIncident.Lifecycle(recentCreatedAt, null));
    incidentStore.save(recentIncident);
    decisionStore.save("msg-rec-1", recentIncidentId, recentSensitiveText, recentCreatedAt);

    // 3. Verificar estado PRE-PURGA: ambos tienen sus textos legibles
    ModerationIncident beforeOld = incidentStore.findById(oldIncidentId).orElseThrow();
    assertThat(beforeOld.getMessagePreview()).isEqualTo(oldSensitiveText);
    assertThat(beforeOld.isPurged()).isFalse();

    ModerationIncident beforeRecent = incidentStore.findById(recentIncidentId).orElseThrow();
    assertThat(beforeRecent.getMessagePreview()).isEqualTo(recentSensitiveText);
    assertThat(beforeRecent.isPurged()).isFalse();

    ModerationMetricsService.ModerationMetricsSummary metricsBefore =
        metricsService.getCourseMetrics("curso-42");
    assertThat(metricsBefore.totalIncidents()).isEqualTo(2L);

    // 4. Ejecutar el job de purga
    purgeJob.executePurge();

    // 5. Verificar estado POST-PURGA:
    // Registro viejo destruido de forma irreversible
    ModerationIncident afterOld = incidentStore.findById(oldIncidentId).orElseThrow();
    assertThat(afterOld.getMessagePreview()).isNull();
    assertThat(afterOld.isPurged()).isTrue();
    assertThat(afterOld.getPurgedAt()).isNotNull();

    assertThat(appealStore.getAppealReason(oldIncidentId)).isNull();
    assertThat(resolutionStore.getResolutionReason(oldIncidentId)).isNull();
    assertThat(decisionStore.getMessageText(oldIncidentId)).isNull();

    // Registro reciente permanece completamente INTACTO
    ModerationIncident afterRecent = incidentStore.findById(recentIncidentId).orElseThrow();
    assertThat(afterRecent.getMessagePreview()).isEqualTo(recentSensitiveText);
    assertThat(afterRecent.isPurged()).isFalse();
    assertThat(afterRecent.getPurgedAt()).isNull();
    assertThat(decisionStore.getMessageText(recentIncidentId)).isEqualTo(recentSensitiveText);

    // 6. Verificar métricas agregadas post-purga: 100% idénticas
    ModerationMetricsService.ModerationMetricsSummary metricsAfter =
        metricsService.getCourseMetrics("curso-42");
    assertThat(metricsAfter.totalIncidents()).isEqualTo(metricsBefore.totalIncidents());
    assertThat(metricsAfter.incidentsByReason()).isEqualTo(metricsBefore.incidentsByReason());
    assertThat(metricsAfter.confirmedResolutions()).isEqualTo(metricsBefore.confirmedResolutions());
  }

  private void wireMetricsMock(JdbcTemplate jdbcTemplate) {
    when(jdbcTemplate.queryForObject(
            contains("COUNT(*) FROM llm.moderation_incidents"),
            eq(Long.class),
            any(Object[].class)))
        .thenAnswer(inv -> (long) incidentStore.count());

    doAnswer(
            invocation -> {
              RowCallbackHandler rch = invocation.getArgument(1);
              for (var entry : incidentStore.countsByReason().entrySet()) {
                java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
                when(rs.getString("reason")).thenReturn(entry.getKey());
                when(rs.getLong("cnt")).thenReturn(entry.getValue());
                rch.processRow(rs);
              }
              return null;
            })
        .when(jdbcTemplate)
        .query(
            contains("GROUP BY i.reason_code"), any(RowCallbackHandler.class), any(Object[].class));

    doAnswer(
            invocation -> {
              RowCallbackHandler rch = invocation.getArgument(1);
              for (var entry : incidentStore.countsByStatus().entrySet()) {
                java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
                when(rs.getString("status")).thenReturn(entry.getKey());
                when(rs.getLong("cnt")).thenReturn(entry.getValue());
                rch.processRow(rs);
              }
              return null;
            })
        .when(jdbcTemplate)
        .query(contains("GROUP BY i.status"), any(RowCallbackHandler.class), any(Object[].class));

    when(jdbcTemplate.queryForObject(
            contains("COUNT(*) FROM llm.moderation_appeals"), eq(Long.class), any(Object[].class)))
        .thenReturn(1L);

    doAnswer(
            invocation -> {
              RowCallbackHandler rch = invocation.getArgument(1);
              java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
              when(rs.getString("resolution")).thenReturn("CONFIRMED");
              when(rs.getLong("cnt")).thenReturn(1L);
              rch.processRow(rs);
              return null;
            })
        .when(jdbcTemplate)
        .query(
            contains("GROUP BY r.resolution"), any(RowCallbackHandler.class), any(Object[].class));
  }

  // Adaptadores en memoria fieles a los contratos de repositorio para test de integración
  private static class InMemoryIncidentStore {
    private final ConcurrentHashMap<UUID, ModerationIncidentEntity> map = new ConcurrentHashMap<>();

    public void save(ModerationIncident inc) {
      var entity =
          new ModerationIncidentEntity(
              inc.getId(),
              new ModerationIncidentEntity.IncidentContext(
                  inc.getMessageId(), inc.getUserId(), inc.getCourseId()),
              inc.getStatus(),
              inc.getReasonCode(),
              inc.getMessagePreview(),
              inc.getCreatedAt());
      entity.setOrganizationId(ORG);
      map.put(inc.getId(), entity);
    }

    public Optional<ModerationIncident> findById(UUID id) {
      ModerationIncidentEntity e = map.get(id);
      if (e == null) {
        return Optional.empty();
      }
      return Optional.of(
          new ModerationIncident(
              e.getId(),
              new ModerationIncident.IncidentContext(
                  e.getMessageId(), e.getUserId(), e.getCourseId()),
              e.getStatus(),
              e.getReasonCode(),
              e.getMessagePreview(),
              new ModerationIncident.Lifecycle(e.getCreatedAt(), e.getPurgedAt())));
    }

    public int count() {
      return map.size();
    }

    public java.util.Map<String, Long> countsByReason() {
      java.util.Map<String, Long> res = new java.util.HashMap<>();
      map.values().forEach(e -> res.merge(e.getReasonCode(), 1L, Long::sum));
      return res;
    }

    public java.util.Map<String, Long> countsByStatus() {
      java.util.Map<String, Long> res = new java.util.HashMap<>();
      map.values().forEach(e -> res.merge(e.getStatus(), 1L, Long::sum));
      return res;
    }

    public SpringDataModerationIncidentRepository springDataRepository() {
      SpringDataModerationIncidentRepository repo =
          mock(SpringDataModerationIncidentRepository.class);
      // Incidentes de un curso sin dueña registrada: rigen los valores por defecto.
      when(repo.findOrganizationsWithUnpurged()).thenReturn(java.util.List.of(ORG));
      when(repo.findUnpurgedBefore(any(), any(OffsetDateTime.class), any()))
          .thenAnswer(
              inv -> {
                OffsetDateTime cutoff = inv.getArgument(1);
                String status = inv.getArgument(2);
                return map.values().stream()
                    .filter(e -> e.getPurgedAt() == null)
                    .filter(
                        e -> e.getCreatedAt().isBefore(cutoff) || e.getCreatedAt().isEqual(cutoff))
                    .filter(e -> status == null || e.getStatus().equalsIgnoreCase(status))
                    .toList();
              });

      when(repo.purgeIncidentsByIds(any(), any()))
          .thenAnswer(
              inv -> {
                Collection<UUID> ids = inv.getArgument(0);
                OffsetDateTime purgedAt = inv.getArgument(1);
                int count = 0;
                for (UUID id : ids) {
                  ModerationIncidentEntity e = map.get(id);
                  if (e != null) {
                    e.setMessagePreview(null);
                    e.setPurgedAt(purgedAt);
                    count++;
                  }
                }
                return count;
              });

      return repo;
    }
  }

  private static class InMemoryAppealStore {
    private final java.util.Map<UUID, String> reasonsByIncident =
        java.util.Collections.synchronizedMap(new java.util.HashMap<>());

    public void save(UUID incidentId, String appealReason) {
      reasonsByIncident.put(incidentId, appealReason);
    }

    public String getAppealReason(UUID incidentId) {
      return reasonsByIncident.get(incidentId);
    }

    public SpringDataModerationAppealRepository springDataRepository() {
      SpringDataModerationAppealRepository repo = mock(SpringDataModerationAppealRepository.class);
      when(repo.purgeAppealsByIncidentIds(any(), any()))
          .thenAnswer(
              inv -> {
                Collection<UUID> ids = inv.getArgument(0);
                int count = 0;
                for (UUID id : ids) {
                  if (reasonsByIncident.containsKey(id)) {
                    reasonsByIncident.put(id, null);
                    count++;
                  }
                }
                return count;
              });
      return repo;
    }
  }

  private static class InMemoryResolutionStore {
    private final java.util.Map<UUID, String> reasonsByIncident =
        java.util.Collections.synchronizedMap(new java.util.HashMap<>());

    public void save(UUID incidentId, String resolutionReason) {
      reasonsByIncident.put(incidentId, resolutionReason);
    }

    public String getResolutionReason(UUID incidentId) {
      return reasonsByIncident.get(incidentId);
    }

    public SpringDataModerationResolutionRepository springDataRepository() {
      SpringDataModerationResolutionRepository repo =
          mock(SpringDataModerationResolutionRepository.class);
      when(repo.purgeResolutionsByIncidentIds(any()))
          .thenAnswer(
              inv -> {
                Collection<UUID> ids = inv.getArgument(0);
                int count = 0;
                for (UUID id : ids) {
                  if (reasonsByIncident.containsKey(id)) {
                    reasonsByIncident.put(id, null);
                    count++;
                  }
                }
                return count;
              });
      return repo;
    }
  }

  private static class InMemoryDecisionStore {
    private final java.util.Map<UUID, String> textsByIncident =
        java.util.Collections.synchronizedMap(new java.util.HashMap<>());

    public void save(String messageId, UUID incidentId, String text, OffsetDateTime createdAt) {
      if (incidentId != null) {
        textsByIncident.put(incidentId, text);
      }
    }

    public String getMessageText(UUID incidentId) {
      return textsByIncident.get(incidentId);
    }

    public ModerationDecisionJdbcRepository decisionJdbcRepository() {
      ModerationDecisionJdbcRepository repo = mock(ModerationDecisionJdbcRepository.class);
      when(repo.purgeByIncidentIds(any(), any()))
          .thenAnswer(
              inv -> {
                Collection<UUID> ids = inv.getArgument(0);
                int count = 0;
                for (UUID id : ids) {
                  if (textsByIncident.containsKey(id)) {
                    textsByIncident.put(id, null);
                    count++;
                  }
                }
                return count;
              });
      when(repo.purgeStandaloneBefore(any(), any())).thenReturn(0);
      return repo;
    }
  }
}
