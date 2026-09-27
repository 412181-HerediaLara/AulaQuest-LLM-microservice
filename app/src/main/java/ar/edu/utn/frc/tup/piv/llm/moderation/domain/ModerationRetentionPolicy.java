package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/** Política de retención de evidencia de moderación. */
@JsonIgnoreProperties(ignoreUnknown = true)
public final class ModerationRetentionPolicy {
  /** Mínima cantidad de días permitida para retener evidencia. */
  private static final int MINIMUM_RETENTION_DAYS = 1;
  /** Identificador de la política. */
  private final UUID idValue;
  /** Tipo de incidente. */
  private final String incidentTypeValue;
  /** Severidad aplicable. */
  private final String severityValue;
  /** Días de retención. */
  private final int retentionDaysValue;
  /** Instante de actualización. */
  private final OffsetDateTime updatedAtValue;
  /** Autor de actualización. */
  private final String updatedByValue;
  /** Revisión optimista. */
  private final long versionValue;

  @JsonCreator
  ModerationRetentionPolicy(
      @JsonProperty("id") UUID id,
      @JsonProperty("incidentType") String incidentType,
      @JsonProperty("severity") String severity,
      @JsonProperty("retentionDays") int retentionDays,
      @JsonProperty("updatedAt") OffsetDateTime updatedAt,
      @JsonProperty("updatedBy") String updatedBy,
      @JsonProperty("version") long version) {
    this.idValue = id;
    this.incidentTypeValue = Objects.requireNonNull(incidentType, "incidentType no puede ser nulo.");
    if (retentionDays < MINIMUM_RETENTION_DAYS) {
      throw new IllegalArgumentException("retentionDays debe ser al menos 1 día.");
    }
    this.severityValue = blankOrDefault(severity, "DEFAULT");
    this.retentionDaysValue = retentionDays;
    this.updatedAtValue = updatedAt == null ? OffsetDateTime.now() : updatedAt;
    this.updatedByValue = blankOrDefault(updatedBy, "SYSTEM");
    this.versionValue = version;
  }

  /** Datos funcionales de retención.
   * @param incidentType tipo de incidente
   * @param severity severidad aplicable
   * @param retentionDays días de retención */
  public record Details(String incidentType, String severity, int retentionDays) { }
  /** Datos de auditoría y control optimista.
   * @param updatedAt instante de actualización
   * @param updatedBy autor de la actualización
   * @param version revisión optimista */
  public record Audit(OffsetDateTime updatedAt, String updatedBy, long version) { }

  /** Crea una política desde sus grupos semánticos.
   * @param id identificador de la política
   * @param details datos funcionales
   * @param audit datos de auditoría
   * @return política inmutable creada */
  public static ModerationRetentionPolicy of(UUID id, Details details, Audit audit) {
    return new ModerationRetentionPolicy(
        id,
        details.incidentType(),
        details.severity(),
        details.retentionDays(),
        audit.updatedAt(),
        audit.updatedBy(),
        audit.version());
  }
  /** Crea una política nueva con defaults institucionales.
   * @param incidentType tipo de incidente
   * @param retentionDays días de retención
   * @return política nueva */
  public static ModerationRetentionPolicy of(String incidentType, int retentionDays) {
    return of(
        UUID.randomUUID(),
        new Details(incidentType, "DEFAULT", retentionDays),
        new Audit(OffsetDateTime.now(), "SYSTEM", 1L));
  }
  private static String blankOrDefault(String value, String fallback) {
    return value == null || value.isBlank() ? fallback : value;
  }
  /** @return identificador de la política */
  @JsonProperty("id") public UUID id() {
    return idValue;
  }
  /** @return tipo de incidente */
  @JsonProperty("incidentType") public String incidentType() {
    return incidentTypeValue;
  }
  /** @return severidad aplicable */
  @JsonProperty("severity") public String severity() {
    return severityValue;
  }
  /** @return días de retención */
  @JsonProperty("retentionDays") public int retentionDays() {
    return retentionDaysValue;
  }
  /** @return instante de actualización */
  @JsonProperty("updatedAt") public OffsetDateTime updatedAt() {
    return updatedAtValue;
  }
  /** @return autor de la actualización */
  @JsonProperty("updatedBy") public String updatedBy() {
    return updatedByValue;
  }
  /** @return revisión optimista */
  @JsonProperty("version") public long version() {
    return versionValue;
  }
}
