package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialRefreshLockPort;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

/** Bloqueo de transacción por credencial, para refrescar sus tokens una sola vez. */
@Repository
public class JdbcCredentialRefreshLock implements CredentialRefreshLockPort {
  /** Prefijo de la clave del bloqueo, para no chocar con otros usos. */
  private static final String LOCK_PREFIX = "credential-refresh:";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC */
  public JdbcCredentialRefreshLock(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public void lockCredential(UUID credentialId) {
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))",
        (RowCallbackHandler) rs -> { }, LOCK_PREFIX + credentialId);
  }
}
