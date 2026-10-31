package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Registro de claves de idempotencia para no reprocesar comandos duplicados. */
@Repository
public class IdempotencyRepository implements VerificationIdempotencyPort {
  /** Estado HTTP histórico del reuso de clave (422, no el 409 del catálogo). */
  private static final int HTTP_UNPROCESSABLE = 422;

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Deserializa las respuestas idempotentes almacenadas. */
  private final ObjectMapper mapper;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param mapperParam deserializador de respuestas idempotentes. */
  public IdempotencyRepository(JdbcTemplate jdbcParam, ObjectMapper mapperParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
  }

  /** @param operation nombre de la operación.
   * @param actor identidad del llamador.
   * @param key clave de idempotencia.
   * @param hash hash del payload de la petición.
   * @return vacío si es la primera vez, o la respuesta ya completada */
  @Override
  public Optional<JsonNode> replay(String operation, CallerIdentity actor, UUID key, String hash) {
    // "on conflict do nothing" y no capturar DuplicateKeyException: en
    // PostgreSQL esa violación aborta la transacción y el select fallaría.
    int inserted =
        jdbc.update(
            "insert into llm.idempotency_requests (operation, caller_service, delegated_user_id,"
                + " idempotency_key, request_hash) values (?, ?, ?, ?, ?) on conflict (operation,"
                + " caller_service, delegated_user_id, idempotency_key) do nothing",
            operation,
            actor.serviceId(),
            actor.delegatedUserId(),
            key,
            hash);
    if (inserted > 0) {
      return Optional.empty();
    }
    // "for update": dentro de una transacción, un pedido concurrente con la
    // misma
    // clave espera a que este confirme en lugar de leer la respuesta anterior.
    return jdbc.query(
        "select request_hash, response_body from llm.idempotency_requests where operation = ? and"
            + " caller_service = ? and delegated_user_id = ? and idempotency_key = ? for update",
        rs -> {
          if (!rs.next()) {
            throw new DuplicateKeyException("La Idempotency-Key existe pero no se pudo leer");
          }
          if (!hash.equals(rs.getString("request_hash"))) {
            throw new CodedException(
                    CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED,
                    "La Idempotency-Key fue usada con otro payload")
                .withHttpStatus(HTTP_UNPROCESSABLE);
          }
          String response = rs.getString("response_body");
          if (response == null) {
            throw new CodedException(
                CatalogCodes.LLM_REQUEST_IN_PROGRESS, "La solicitud original sigue en curso");
          }
          return Optional.of(parse(response));
        },
        operation,
        actor.serviceId(),
        actor.delegatedUserId(),
        key);
  }

  private JsonNode parse(String response) {
    try {
      return mapper.readTree(response);
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo leer la solicitud idempotente", exception);
    }
  }

  /** Marca una operación idempotente como completada, guardando el recurso.
   * @param operation nombre de la operación.
   * @param actor identidad del llamador.
   * @param key clave de idempotencia.
   * @param resourceId recurso creado por la operación.
   * @param response cuerpo de la respuesta a guardar para futuras */
  @Override
  public void complete(
      String operation, CallerIdentity actor, UUID key, UUID resourceId, JsonNode response) {
    jdbc.update(
        "update llm.idempotency_requests set resource_id = ?, response_status = 201, response_body"
            + " = ?::jsonb, completed_at = now() where operation = ? and caller_service = ? and"
            + " delegated_user_id = ? and idempotency_key = ?",
        resourceId,
        response.toString(),
        operation,
        actor.serviceId(),
        actor.delegatedUserId(),
        key);
  }

  /** Libera una clave de idempotencia reservada si no llegó a completarse.
   * @param operation nombre de la operación
   * @param actor identidad del llamador
   * @param key clave de idempotencia */
  @Override
  public void release(String operation, CallerIdentity actor, UUID key) {
    if (key == null || actor == null) {
      return;
    }
    jdbc.update(
        "delete from llm.idempotency_requests where operation = ? and caller_service = ? and"
            + " delegated_user_id = ? and idempotency_key = ? and response_body is null",
        operation,
        actor.serviceId(),
        actor.delegatedUserId(),
        key);
  }
}
