package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Verifies V102 creates the ID-only registry without source names. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class V102MigrationIT extends AbstractIntegrationIT {
  @Test
  void createsRequiredResourceTablesAndNoNameSnapshotTable() {
    assertThat(jdbc.queryForObject(
        "select count(*) from information_schema.tables where table_schema='llm'"
            + " and table_name in ('calibration_required_resources',"
            + "'calibration_required_resource_activity',"
            + "'calibration_required_resource_sync_batches')", Integer.class)).isEqualTo(3);
    assertThat(jdbc.queryForObject(
        "select count(*) from information_schema.columns where table_schema='llm'"
            + " and table_name='calibration_required_resources' and column_name in "
            + "('display_name','current_name_version')", Integer.class)).isZero();
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.flyway_schema_history where version='102' and success",
        Integer.class)).isEqualTo(1);
  }
}
