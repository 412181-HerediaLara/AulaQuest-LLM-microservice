package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RequiredResourceRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** JDBC adapter for the service-owned required-resource registry. */
@Repository
@SuppressWarnings("PMD.DesignForExtension")
public class RequiredResourceRepository implements RequiredResourceRegistryPort {
  /** Projection columns selected by registry reads. */
  private static final String RESOURCE_COLUMNS = "resource_id,resource_type,external_resource_id,"
      + "course_cohort_id,source_active,requires_calibration,source_version,last_source_event_id,"
      + "registered_at,updated_at,deactivated_at,reactivated_at";
  /** JDBC access to the service-owned schema. */
  private final JdbcTemplate jdbc;
  /** Maps registry rows to immutable domain records. */
  private final RequiredResourceRowMapper mapper = new RequiredResourceRowMapper();

  /** @param jdbcParam JDBC access */
  public RequiredResourceRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** @return matching source projection */
  @Override
  public Optional<RequiredResource> find(RequiredResource.ResourceType type, UUID resourceId,
      UUID courseCohortId) {
    return jdbc.query("select " + RESOURCE_COLUMNS + " from llm.calibration_required_resources"
            + " where resource_type=? and external_resource_id=? and course_cohort_id=?",
        mapper, type.name(), resourceId, courseCohortId).stream().findFirst();
  }

  /** @return all source projections in the cohort */
  @Override
  public List<RequiredResource> findByCourse(UUID courseCohortId) {
    return jdbc.query("select " + RESOURCE_COLUMNS + " from llm.calibration_required_resources"
        + " where course_cohort_id=? order by resource_type, external_resource_id", mapper,
        courseCohortId);
  }

  /** @return upserted source projection */
  @Override
  @Transactional
  public RequiredResource upsert(RequiredResource resource) {
    jdbc.update("insert into llm.calibration_required_resources (resource_type,"
            + "external_resource_id,course_cohort_id,source_active,requires_calibration,"
            + "source_version,last_source_event_id,registered_at,updated_at,deactivated_at,"
            + "reactivated_at) values (?,?,?,?,?,?,?,?,?,?,?) on conflict (resource_type,"
            + "external_resource_id,course_cohort_id) do update set source_active=excluded.source_active,"
            + "requires_calibration=excluded.requires_calibration,source_version=excluded.source_version,"
            + "last_source_event_id=excluded.last_source_event_id,updated_at=excluded.updated_at,"
            + "deactivated_at=excluded.deactivated_at,reactivated_at=excluded.reactivated_at",
        resource.resourceType().name(), resource.externalResourceId(), resource.courseCohortId(),
        resource.sourceActive(), resource.requiresCalibration(), resource.sourceVersion(),
        resource.lastSourceEventId(), Timestamp.from(resource.registeredAt()),
        Timestamp.from(resource.updatedAt()), instant(resource.deactivatedAt()),
        instant(resource.reactivatedAt()));
    return find(resource.resourceType(), resource.externalResourceId(), resource.courseCohortId())
        .orElseThrow();
  }

  /** Records source activity idempotently. */
  @Override
  public void appendActivity(RequiredResource resource, UUID eventId, String requestId,
      String traceparent) {
    jdbc.update("insert into llm.calibration_required_resource_activity (resource_id,"
            + "source_active,requires_calibration,source_version,event_id,request_id,traceparent)"
            + " select resource_id,?,?,?,?,?,? from llm.calibration_required_resources where"
            + " resource_type=? and external_resource_id=? and course_cohort_id=?"
            + " on conflict (resource_id,source_version) do nothing",
        resource.sourceActive(), resource.requiresCalibration(), resource.sourceVersion(), eventId,
        requestId, traceparent, resource.resourceType().name(), resource.externalResourceId(),
        resource.courseCohortId());
  }

  /** Persists a complete-sync audit record, tolerating a repeated batch. */
  @Override
  public void saveSyncBatch(UUID syncBatchId, long snapshotVersion, String requestId,
      String traceparent, int itemCount, int appliedCount, int rejectedCount) {
    jdbc.update("insert into llm.calibration_required_resource_sync_batches (sync_batch_id,"
            + "snapshot_version,request_id,traceparent,item_count,applied_count,rejected_count)"
            + " values (?,?,?,?,?,?,?) on conflict do nothing",
        syncBatchId, snapshotVersion, requestId, traceparent, itemCount, appliedCount,
        rejectedCount);
  }

  private static Timestamp instant(Instant value) {
    return value == null ? null : Timestamp.from(value);
  }
}
