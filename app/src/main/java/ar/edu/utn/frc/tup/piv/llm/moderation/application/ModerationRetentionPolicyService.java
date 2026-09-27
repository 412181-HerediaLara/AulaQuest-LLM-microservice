package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationRetentionPolicyEntity;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.SpringDataModerationRetentionPolicyRepository;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Servicio de aplicación para consultar y actualizar políticas de retención
 * versionadas (LLM-S13-H02 / T1 / CA4). */
@Service
public class ModerationRetentionPolicyService {

  /** Días mínimos de retención aceptados; entradas por debajo se ignoran. */
  private static final int MIN_RETENTION_DAYS = 1;

  /** Repositorio JPA de políticas de retención por tipo de incidente. */
  private final SpringDataModerationRetentionPolicyRepository repository;

  /** @param repositoryParam repositorio JPA de políticas de retención */
  public ModerationRetentionPolicyService(
      SpringDataModerationRetentionPolicyRepository repositoryParam) {
    this.repository = repositoryParam;
  }

  /** No pensado para extensión.
   * @return las políticas de retención vigentes, por tipo de incidente */
  @Transactional(readOnly = true)
  public Map<String, Integer> getPolicies() {
    List<ModerationRetentionPolicyEntity> all = repository.findAll();
    Map<String, Integer> result = new LinkedHashMap<>();
    for (ModerationRetentionPolicyEntity entity : all) {
      result.put(entity.getIncidentType(), entity.getRetentionDays());
    }
    return result;
  }

  /** Actualiza (o crea) políticas de retención, versionadas vía {@code
   * updatedAt}/{@code updatedBy}; ignora entradas por debajo del mínimo.
   * @param payload mapa de tipo de incidente a nueva cantidad de días
   * @param updatedBy id o rol de quien actualiza las políticas
   * @return las políticas de retención vigentes tras la actualización */
  @Transactional
  public Map<String, Integer> updatePolicies(Map<String, Object> payload, String updatedBy) {
    if (payload == null || payload.isEmpty()) {
      return getPolicies();
    }

    String actor = (updatedBy != null && !updatedBy.isBlank()) ? updatedBy.trim() : "ADMIN";
    OffsetDateTime now = OffsetDateTime.now();

    for (Map.Entry<String, Object> entry : payload.entrySet()) {
      String incidentType = entry.getKey().trim();
      int days = extractDays(entry.getValue());
      if (days < MIN_RETENTION_DAYS) {
        continue;
      }

      var existingOpt = repository.findByIncidentTypeAndSeverity(incidentType, "DEFAULT");
      if (existingOpt.isPresent()) {
        ModerationRetentionPolicyEntity entity = existingOpt.get();
        entity.setRetentionDays(days);
        entity.setUpdatedAt(now);
        entity.setUpdatedBy(actor);
        repository.save(entity);
      } else {
        repository.save(newPolicyEntity(incidentType, days, now, actor));
      }
    }

    return getPolicies();
  }

  /** @param incidentType tipo de incidente al que aplica la política nueva
   * @param days días de retención
   * @param now momento de creación/actualización
   * @param actor id o rol de quien la crea
   * @return una nueva política de retención, versión inicial */
  private ModerationRetentionPolicyEntity newPolicyEntity(
      String incidentType, int days, OffsetDateTime now, String actor) {
    return new ModerationRetentionPolicyEntity(
        UUID.randomUUID(),
        incidentType,
        "DEFAULT",
        days,
        new ModerationRetentionPolicyEntity.Audit(now, actor, 1L));
  }

  private int extractDays(Object value) {
    if (value instanceof Number num) {
      return num.intValue();
    }
    if (value instanceof Map<?, ?> map) {
      return extractDaysFromMap(map);
    }
    return parseIntOrDefault(value, -1);
  }

  /**
   * Busca los días bajo las claves conocidas.
   *
   * @param map representación recibida de la política
   * @return días encontrados o un valor inválido
   */
  private int extractDaysFromMap(Map<?, ?> map) {
    Object daysVal = map.get("retentionDays");
    if (daysVal == null) {
      daysVal = map.get("retention_days");
    }
    if (daysVal == null) {
      daysVal = map.get("days");
    }
    if (daysVal instanceof Number num) {
      return num.intValue();
    }
    return parseIntOrDefault(daysVal, -1);
  }

  private int parseIntOrDefault(Object value, int defaultValue) {
    if (value == null) {
      return defaultValue;
    }
    try {
      return Integer.parseInt(value.toString().trim());
    } catch (NumberFormatException ignored) {
      return defaultValue;
    }
  }
}
