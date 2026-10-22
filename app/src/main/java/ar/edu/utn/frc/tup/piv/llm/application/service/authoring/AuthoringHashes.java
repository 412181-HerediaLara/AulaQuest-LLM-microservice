package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Canonical snapshot and payload hashes. The manifest is the compact JSON
 * array of {@code {path,content,sha256}} ordered by ascending path bytes, so
 * the hash does not depend on the order in which Practical builds the array. */
@Component
public class AuthoringHashes {
  /** Hash algorithm. */
  private static final String SHA_256 = "SHA-256";
  /** Ascending UTF-8 byte order, not Java UTF-16 code units. */
  private static final Comparator<String> UTF8_ORDER = AuthoringHashes::compareUtf8;
  /** JSON serializer. */
  private final ObjectMapper mapper;

  /** @param mapperParam JSON serializer */
  public AuthoringHashes(ObjectMapper mapperParam) {
    this.mapper = mapperParam;
  }

  /**
   * @param content file content
   * @return lowercase hexadecimal SHA-256
   */
  public String sha256(String content) {
    try {
      MessageDigest digest = MessageDigest.getInstance(SHA_256);
      return HexFormat.of().formatHex(digest.digest(content.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is not available", exception);
    }
  }

  /**
   * @param snapshot manifest files
   * @return SHA-256 of the canonical array
   */
  public String manifestSha256(List<SnapshotFile> snapshot) {
    ArrayNode array = mapper.createArrayNode();
    snapshot.stream()
        .sorted(Comparator.comparing(SnapshotFile::path, UTF8_ORDER))
        .forEach(file -> array.add(fileNode(file)));
    return sha256(write(array));
  }

  /**
   * @param challengeId request challenge
   * @param baseRevision repository revision
   * @param snapshotSha256 manifest hash
   * @param instruction teacher instruction
   * @param snapshot manifest files
   * @return SHA-256 of the canonical request representation
   */
  public String payloadSha256(
      UUID challengeId,
      String baseRevision,
      String snapshotSha256,
      String instruction,
      List<SnapshotFile> snapshot) {
    ObjectNode payload = mapper.createObjectNode();
    payload.put("challenge_id", challengeId.toString());
    payload.put("base_revision", baseRevision);
    payload.put("snapshot_sha256", snapshotSha256);
    payload.put("instruction", instruction);
    ArrayNode files = payload.putArray("snapshot");
    snapshot.stream()
        .sorted(Comparator.comparing(SnapshotFile::path, UTF8_ORDER))
        .forEach(file -> files.add(fileNode(file)));
    return sha256(write(payload));
  }

  private static int compareUtf8(String left, String right) {
    byte[] a = left.getBytes(StandardCharsets.UTF_8);
    byte[] b = right.getBytes(StandardCharsets.UTF_8);
    int length = Math.min(a.length, b.length);
    for (int index = 0; index < length; index++) {
      int difference = (a[index] & 0xFF) - (b[index] & 0xFF);
      if (difference != 0) {
        return difference;
      }
    }
    return a.length - b.length;
  }

  private ObjectNode fileNode(SnapshotFile file) {
    ObjectNode node = mapper.createObjectNode();
    node.put("path", file.path());
    node.put("content", file.content());
    node.put("sha256", file.sha256());
    return node;
  }

  private String write(Object value) {
    try {
      return mapper.writeValueAsString(value);
    } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
      throw new IllegalStateException("Could not serialize the authoring hash", exception);
    }
  }

  /**
   * @param snapshot received files
   * @return duplicate paths found
   */
  public static List<String> duplicatePaths(List<SnapshotFile> snapshot) {
    return snapshot.stream()
        .filter(Objects::nonNull)
        .collect(Collectors.groupingBy(SnapshotFile::path, Collectors.counting()))
        .entrySet()
        .stream()
        .filter(entry -> entry.getValue() > 1)
        .map(java.util.Map.Entry::getKey)
        .sorted()
        .toList();
  }
}
