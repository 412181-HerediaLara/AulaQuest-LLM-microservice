package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContentHash;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.StoredProviderResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProviderResponsePort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Respuestas crudas de los proveedores sobre JDBC (MOD-H10b). La tabla es
 * append-only: una clave ya guardada no se pisa. Nunca guarda texto. */
@Repository
public class ModerationProviderResponseJdbcRepository implements ModerationProviderResponsePort {

  /** Columnas leídas, en el orden que espera {@link #toStored}. */
  private static final String COLUMNS = """
      content_hash, provider, score, flagged, category, created_at
      """;

  /** Acceso a la base. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso a la base */
  public ModerationProviderResponseJdbcRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Guarda una respuesta si no hay otra para la clave. No pensado para extensión.
   * @param contentHash huella del texto que recibió el proveedor
   * @param config con qué respondió
   * @param result lo que dijo
   * @return true si la guardó */
  @Override
  public boolean save(String contentHash, ProviderConfig config, ClassificationResult result) {
    return jdbc.update("""
        insert into llm.moderation_provider_responses (content_hash, provider, model,
          config_fingerprint, score, flagged, category)
        values (?, ?, ?, ?, ?, ?, ?)
        on conflict (content_hash, provider, model, config_fingerprint) do nothing
        """, contentHash, config.provider(), config.model(), config.fingerprint(),
        result.score(), result.flagged(), result.category()) > 0;
  }

  /** Una respuesta guardada. No pensado para extensión.
   * @param contentHash huella del texto que recibió el proveedor
   * @param config con qué respondió
   * @return la respuesta, si hay */
  @Override
  public Optional<StoredProviderResponse> find(String contentHash, ProviderConfig config) {
    return Optional.ofNullable(findAll(List.of(contentHash), config).get(contentHash));
  }

  /** Las respuestas guardadas de varias huellas. No pensado para extensión.
   * @param contentHashes huellas pedidas
   * @param config con qué respondió
   * @return las que están guardadas, por huella */
  @Override
  public Map<String, StoredProviderResponse> findAll(
      Collection<String> contentHashes, ProviderConfig config) {
    Map<String, StoredProviderResponse> found = new HashMap<>();
    if (contentHashes.isEmpty()) {
      return found;
    }
    contentHashes.forEach(ModerationProviderResponseJdbcRepository::requireHash);
    jdbc.query("select " + COLUMNS + """
        from llm.moderation_provider_responses
        where provider = ? and model = ? and config_fingerprint = ?
          and content_hash = any (string_to_array(?, ','))
        """, rs -> {
          found.put(rs.getString("content_hash").trim(), toStored(rs));
        }, config.provider(), config.model(), config.fingerprint(),
        String.join(",", contentHashes));
    return found;
  }

  private static void requireHash(String contentHash) {
    if (!ContentHash.isSha256(contentHash)) {
      throw new IllegalArgumentException("La huella debe ser un SHA-256 en hexadecimal");
    }
  }

  private static StoredProviderResponse toStored(ResultSet rs) throws SQLException {
    return new StoredProviderResponse(
        new ClassificationResult(rs.getDouble("score"), rs.getBoolean("flagged"),
            rs.getString("category"), rs.getString("provider")),
        rs.getTimestamp("created_at").toInstant());
  }
}
