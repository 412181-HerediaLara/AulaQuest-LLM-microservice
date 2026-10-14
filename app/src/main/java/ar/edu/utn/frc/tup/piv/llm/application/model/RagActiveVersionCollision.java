package ar.edu.utn.frc.tup.piv.llm.application.model;

import org.springframework.dao.DuplicateKeyException;

/** Detects conflicts with the single-active-version constraint. */
public final class RagActiveVersionCollision {
  /** Database index name enforcing one active document version. */
  private static final String INDEX_NAME = "rag_documents_one_active_version_idx";

  private RagActiveVersionCollision() { }

  /** @param collision duplicate key raised while activating a document
   * @return whether the active-version constraint caused the conflict */
  public static boolean causedByActiveVersion(DuplicateKeyException collision) {
    for (Throwable cause = collision; cause != null; cause = cause.getCause()) {
      String message = cause.getMessage();
      if (message != null && message.contains(INDEX_NAME)) {
        return true;
      }
    }
    return false;
  }
}
