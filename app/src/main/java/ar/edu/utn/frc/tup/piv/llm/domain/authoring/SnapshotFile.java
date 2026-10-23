package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** File in the manifest that Practical sends to LLM.
 * @param path normalized relative path
 * @param content complete UTF-8 content
 * @param sha256 lowercase hexadecimal SHA-256 of the content */
public record SnapshotFile(String path, String content, String sha256) { }
