package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationCompletionLockPort;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Candado de sesión de PostgreSQL (MOD-H10b): se toma en una conexión propia
 * y dura toda la corrida. Si la instancia se cae, la conexión se cierra y el
 * candado se libera. Hay que soltarlo con el unlock antes de devolver la
 * conexión al pool: un candado de sesión sobrevive a la devolución. */
@Component
public class ModerationCompletionJdbcLock implements ModerationCompletionLockPort {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationCompletionJdbcLock.class);
  /** Prefijo de la clave del candado. */
  private static final String KEY_PREFIX = "llm:moderation-completion:";
  /** Toma el candado si está libre. */
  private static final String TRY_LOCK = "select pg_try_advisory_lock(hashtext(?))";
  /** Suelta el candado de esta sesión. */
  private static final String UNLOCK = "select pg_advisory_unlock(hashtext(?))";

  /** Fuente de conexiones. */
  private final DataSource dataSource;

  /** @param dataSourceParam fuente de conexiones */
  public ModerationCompletionJdbcLock(DataSource dataSourceParam) {
    this.dataSource = dataSourceParam;
  }

  /** Toma el candado de un proveedor. No pensado para extensión.
   * @param provider id del proveedor
   * @return el candado, o vacío si ya está tomado */
  @Override
  public Optional<Held> tryAcquire(String provider) {
    String key = KEY_PREFIX + provider;
    try {
      Connection connection = dataSource.getConnection();
      try {
        if (ask(connection, TRY_LOCK, key)) {
          return Optional.of(new Taken(connection, key));
        }
      } catch (SQLException failure) {
        connection.close();
        throw failure;
      }
      connection.close();
      return Optional.empty();
    } catch (SQLException e) {
      throw new IllegalStateException("No se pudo tomar el candado de la corrida", e);
    }
  }

  /** Si alguien lo tiene. No pensado para extensión.
   * @param provider id del proveedor
   * @return true si está tomado */
  @Override
  public boolean isHeld(String provider) {
    Optional<Held> probe = tryAcquire(provider);
    probe.ifPresent(Held::close);
    return probe.isEmpty();
  }

  private static boolean ask(Connection connection, String sql, String key) throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setString(1, key);
      try (ResultSet rs = statement.executeQuery()) {
        return rs.next() && rs.getBoolean(1);
      }
    }
  }

  /** El candado tomado, con la conexión que lo sostiene. */
  private static final class Taken implements Held {
    /** Conexión (sesión) que tiene el candado. */
    private final Connection connection;
    /** Clave del candado. */
    private final String key;

    Taken(Connection connectionParam, String keyParam) {
      this.connection = connectionParam;
      this.key = keyParam;
    }

    @Override
    public void close() {
      try (Connection session = connection) {
        try {
          ask(session, UNLOCK, key);
        } catch (SQLException failure) {
          session.abort(Runnable::run);
          throw failure;
        }
      } catch (SQLException e) {
        LOG.warn("No se pudo soltar el candado de la corrida; el servidor lo suelta con la conexión");
      }
    }
  }
}
