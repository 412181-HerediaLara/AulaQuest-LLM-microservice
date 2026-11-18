package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ByokModelRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/** Baja de un modelo de Codex del catálogo contra Postgres: se borra si nadie lo usa y, si una FK lo impide, sale
 * del catálogo con una baja lógica sin abortar la transacción. */
@Transactional
class ByokCatalogRemovalIT extends AbstractIntegrationIT {
  @Autowired
  private ByokModelRepository models;

  @Test
  void anUnusedCatalogModelIsDeleted() {
    ByokModel added = models.addCatalogModel(TestOrganization.ID, "gpt-removal-free");

    assertThat(models.removeCatalogModel(TestOrganization.ID, added.deploymentId())).isTrue();

    assertThat(count("select count(*) from llm.model_deployments where id = ?", added.deploymentId())).isZero();
  }

  @Test
  void aReferencedCatalogModelIsDisabledInsteadOfFailingTheTransaction() {
    ByokModel added = models.addCatalogModel(TestOrganization.ID, "gpt-removal-used");
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
        + " updated_at) values (?, 'agent', ?, true, now()) on conflict (organization_id, function) do update"
        + " set model_deployment_id=excluded.model_deployment_id", TestOrganization.ID, added.deploymentId());

    assertThat(models.removeCatalogModel(TestOrganization.ID, added.deploymentId())).isTrue();

    assertThat(jdbc.queryForObject("select state from llm.model_deployments where id = ?", String.class,
        added.deploymentId())).isEqualTo("DISABLED");
    assertThat(models.catalogModelExists(TestOrganization.ID, "gpt-removal-used")).isFalse();
  }

  @Test
  void aModelOfAnotherOrganizationIsNotRemoved() {
    ByokModel added = models.addCatalogModel(TestOrganization.ID, "gpt-removal-foreign");

    assertThat(models.removeCatalogModel(UUID.randomUUID(), added.deploymentId())).isFalse();
  }

  private int count(String sql, UUID id) {
    Integer found = jdbc.queryForObject(sql, Integer.class, id);
    return found == null ? 0 : found;
  }
}
