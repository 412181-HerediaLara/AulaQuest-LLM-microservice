package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringPaths;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringChangeSetException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Lector estricto del ChangeSet schema v1: no acepta markdown, texto extra,
 * campos desconocidos ni contexto distinto del pedido persistido. */
@Component
public class ChangeSetJsonReader {
  /** Versión única del contrato. */
  private static final int SCHEMA_VERSION = 1;
  /** Largo máximo de una ruta. */
  private static final int MAX_PATH_LENGTH = 1000;
  /** Serializador JSON. */
  private final ObjectMapper mapper;
  /** Lector que falla ante claves desconocidas o tokens de más. */
  private final ObjectReader reader;

  /** @param mapperParam serializador JSON */
  public ChangeSetJsonReader(ObjectMapper mapperParam) {
    this.mapper = mapperParam;
    this.reader =
        mapper
            .readerFor(Payload.class)
            .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  }

  /**
   * @param raw texto devuelto por el modelo
   * @param expected pedido persistido que el ChangeSet debe referenciar
   * @return el ChangeSet validado
   * @throws InvalidAuthoringChangeSetException si no cumple el schema
   */
  public AuthoringChangeSet read(String raw, AuthoringRequest expected) {
    if (raw == null || raw.isBlank()) {
      throw new InvalidAuthoringChangeSetException("El ChangeSet llegó vacío");
    }
    Payload payload;
    try {
      payload = reader.readValue(raw);
    } catch (JsonProcessingException exception) {
      throw new InvalidAuthoringChangeSetException(
          "El ChangeSet no es un JSON puro del schema v1", exception);
    }
    if (payload == null) {
      throw invalid("El ChangeSet llegó vacío");
    }
    validate(payload, expected);
    return new AuthoringChangeSet(
        payload.schemaVersion(),
        payload.requestId(),
        payload.courseCohortId(),
        payload.challengeId(),
        payload.baseRevision(),
        payload.snapshotSha256(),
        payload.summary(),
        payload.operations().stream().map(ChangeSetJsonReader::toDomain).toList());
  }

  /**
   * @param changeSet ChangeSet validado
   * @return su JSON compacto con claves snake_case
   */
  public String write(AuthoringChangeSet changeSet) {
    Payload payload = new Payload(
        changeSet.schemaVersion(),
        changeSet.requestId(),
        changeSet.courseCohortId(),
        changeSet.challengeId(),
        changeSet.baseRevision(),
        changeSet.snapshotSha256(),
        changeSet.summary(),
        changeSet.operations().stream().map(ChangeSetJsonReader::toPayload).toList());
    try {
      return mapper.writeValueAsString(payload);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudo serializar el ChangeSet", exception);
    }
  }

  private static void validate(Payload payload, AuthoringRequest expected) {
    if (payload.schemaVersion() == null || payload.schemaVersion() != SCHEMA_VERSION) {
      throw invalid("schema_version debe ser 1");
    }
    if (!expected.id().equals(payload.requestId())
        || !expected.courseCohortId().equals(payload.courseCohortId())
        || !expected.challengeId().equals(payload.challengeId())
        || !expected.baseRevision().equals(payload.baseRevision())
        || !expected.snapshotSha256().equals(payload.snapshotSha256())) {
      throw invalid("El ChangeSet no corresponde al pedido persistido");
    }
    if (payload.summary() == null || payload.summary().isBlank()) {
      throw invalid("summary es obligatorio");
    }
    if (payload.operations() == null || payload.operations().isEmpty()) {
      throw invalid("operations no puede quedar vacío");
    }
    Map<String, SnapshotFile> snapshot =
        expected.snapshot().stream()
            .collect(Collectors.toMap(SnapshotFile::path, Function.identity(), (a, b) -> a));
    Set<String> seen = new HashSet<>();
    for (OperationItem item : payload.operations()) {
      validateOperation(item, snapshot, seen);
    }
  }

  private static void validateOperation(
      OperationItem item, Map<String, SnapshotFile> snapshot, Set<String> seen) {
    if (item == null || item.operation() == null || item.operation().isBlank()) {
      throw invalid("Cada operación necesita operation");
    }
    AuthoringOperationKind kind;
    try {
      kind = AuthoringOperationKind.valueOf(item.operation());
    } catch (IllegalArgumentException exception) {
      throw invalid("operation sólo admite CREATE, MODIFY o DELETE");
    }
    String path = item.path();
    if (path == null || path.length() > MAX_PATH_LENGTH || !AuthoringPaths.isSafe(path)) {
      throw invalid("path inválido o fuera del repositorio");
    }
    if (!seen.add(path)) {
      throw invalid("path repetido en el ChangeSet");
    }
    SnapshotFile current = snapshot.get(path);
    switch (kind) {
      case CREATE -> {
        if (current != null) {
          throw invalid("CREATE no puede apuntar a un archivo del snapshot");
        }
        if (item.beforeSha256() != null) {
          throw invalid("CREATE exige before_sha256 nulo");
        }
        if (item.afterContent() == null || item.afterContent().isBlank()) {
          throw invalid("CREATE exige after_content no vacío");
        }
      }
      case MODIFY -> {
        if (current == null) {
          throw invalid("MODIFY exige un archivo del snapshot");
        }
        requireBefore(item, current);
        if (item.afterContent() == null || item.afterContent().isBlank()) {
          throw invalid("MODIFY exige after_content no vacío");
        }
      }
      case DELETE -> {
        if (current == null) {
          throw invalid("DELETE exige un archivo del snapshot");
        }
        requireBefore(item, current);
        if (item.afterContent() != null) {
          throw invalid("DELETE exige after_content nulo");
        }
      }
      default -> throw invalid("operation desconocida");
    }
  }

  private static void requireBefore(OperationItem item, SnapshotFile current) {
    if (item.beforeSha256() == null || !item.beforeSha256().equals(current.sha256())) {
      throw invalid("before_sha256 no coincide con el snapshot");
    }
  }

  private static AuthoringOperation toDomain(OperationItem item) {
    return new AuthoringOperation(
        AuthoringOperationKind.valueOf(item.operation()),
        item.path(),
        item.beforeSha256(),
        item.afterContent());
  }

  private static OperationItem toPayload(AuthoringOperation operation) {
    return new OperationItem(
        operation.operation().name(),
        operation.path(),
        operation.beforeSha256(),
        operation.afterContent());
  }

  private static InvalidAuthoringChangeSetException invalid(String detail) {
    return new InvalidAuthoringChangeSetException(detail);
  }

  /** Forma de cable del ChangeSet. */
  record Payload(
      @JsonProperty("schema_version") Integer schemaVersion,
      @JsonProperty("request_id") UUID requestId,
      @JsonProperty("course_cohort_id") UUID courseCohortId,
      @JsonProperty("challenge_id") UUID challengeId,
      @JsonProperty("base_revision") String baseRevision,
      @JsonProperty("snapshot_sha256") String snapshotSha256,
      String summary,
      List<OperationItem> operations) { }

  /** Forma de cable de una operación. */
  record OperationItem(
      String operation,
      String path,
      @JsonProperty("before_sha256") String beforeSha256,
      @JsonProperty("after_content") String afterContent) { }
}
