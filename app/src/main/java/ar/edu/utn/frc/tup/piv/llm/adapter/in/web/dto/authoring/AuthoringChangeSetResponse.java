package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperation;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

/** ChangeSet schema v1 en snake_case.
 * @param schemaVersion contract version
 * @param requestId UUID durable
 * @param courseCohortId cohorte
 * @param challengeId challenge
 * @param baseRevision repository revision
 * @param snapshotSha256 hash del manifiesto
 * @param summary resumen
 * @param operations cambios */
public record AuthoringChangeSetResponse(
    @JsonProperty("schema_version") int schemaVersion,
    @JsonProperty("request_id") UUID requestId,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("challenge_id") UUID challengeId,
    @JsonProperty("base_revision") String baseRevision,
    @JsonProperty("snapshot_sha256") String snapshotSha256,
    String summary,
    List<Operation> operations) {

  /**
   * @param changeSet ChangeSet validado
   * @return la respuesta de cable
   */
  public static AuthoringChangeSetResponse of(AuthoringChangeSet changeSet) {
    return new AuthoringChangeSetResponse(
        changeSet.schemaVersion(),
        changeSet.requestId(),
        changeSet.courseCohortId(),
        changeSet.challengeId(),
        changeSet.baseRevision(),
        changeSet.snapshotSha256(),
        changeSet.summary(),
        changeSet.operations().stream().map(Operation::of).toList());
  }

  /** Operation in snake_case.
   * @param operation tipo
   * @param path ruta
   * @param beforeSha256 hash previo
   * @param afterContent contenido final */
  public record Operation(
      String operation,
      String path,
      @JsonProperty("before_sha256") String beforeSha256,
      @JsonProperty("after_content") String afterContent) {

    static Operation of(AuthoringOperation operation) {
      return new Operation(
          operation.operation().name(),
          operation.path(),
          operation.beforeSha256(),
          operation.afterContent());
    }
  }
}
