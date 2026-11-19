package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelProviderLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderId;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Proveedor público de un despliegue, derivado igual que en la política de la
 * key del alumno: adaptador de la credencial y su URL base. */
@Repository
public class JdbcModelProviderLookup implements ModelProviderLookupPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio */
  public JdbcModelProviderLookup(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  // Un despliegue cuyo proveedor no se reconoce no tiene id público: vacío.
  /** {@inheritDoc} */
  @Override
  public Optional<String> providerOf(UUID deploymentId) {
    return jdbc.query("select coalesce(c.provider_key, d.provider_key) provider_key,"
        + " c.public_configuration->>'baseUrl' base_url from llm.model_deployments d"
        + " left join llm.provider_credentials c on c.id = d.credential_id where d.id = ?",
        (rs, n) -> ByokProviderId.of(rs.getString("provider_key"), rs.getString("base_url")), deploymentId)
        .stream().filter(java.util.Objects::nonNull).findFirst();
  }
}
