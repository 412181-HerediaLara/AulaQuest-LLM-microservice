package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Lock transaccional del catálogo BYOK de una organización. Lo toman las
 * altas y bajas del catálogo y el guardado de la política del curso, para que
 * una promoción de modelos no se cruce con un fijado validado antes. */
final class ByokCatalogLock {
  /** Prefijo de la clave del advisory lock. */
  private static final String KEY = "llm.byok-catalog:";

  private ByokCatalogLock() {
  }

  /** Espera el lock hasta el fin de la transacción en curso.
   * @param jdbc acceso a la base, dentro de una transacción
   * @param organizationId organización del catálogo */
  static void lock(JdbcTemplate jdbc, UUID organizationId) {
    jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?, 0))", Object.class,
        KEY + organizationId);
  }
}
