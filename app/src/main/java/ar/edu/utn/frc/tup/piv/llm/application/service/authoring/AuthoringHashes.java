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

/** Huellas canónicas del snapshot y del payload. El manifiesto es el arreglo
 * JSON compacto de {@code {path,content,sha256}} ordenado por path ascendente;
 * así el hash no depende del orden en que Prácticos arma el arreglo. */
@Component
public class AuthoringHashes {
  /** Algoritmo de las huellas. */
  private static final String SHA_256 = "SHA-256";
  /** Orden ascendente por bytes UTF-8, no por unidades UTF-16 de Java. */
  private static final Comparator<String> UTF8_ORDER = AuthoringHashes::compareUtf8;
  /** Serializador JSON. */
  private final ObjectMapper mapper;

  /** @param mapperParam serializador JSON */
  public AuthoringHashes(ObjectMapper mapperParam) {
    this.mapper = mapperParam;
  }

  /**
   * @param content contenido de un archivo
   * @return SHA-256 hexadecimal en minúsculas
   */
  public String sha256(String content) {
    try {
      MessageDigest digest = MessageDigest.getInstance(SHA_256);
      return HexFormat.of().formatHex(digest.digest(content.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 no está disponible", exception);
    }
  }

  /**
   * @param snapshot archivos del manifiesto
   * @return SHA-256 del arreglo canónico
   */
  public String manifestSha256(List<SnapshotFile> snapshot) {
    ArrayNode array = mapper.createArrayNode();
    snapshot.stream()
        .sorted(Comparator.comparing(SnapshotFile::path, UTF8_ORDER))
        .forEach(file -> array.add(fileNode(file)));
    return sha256(write(array));
  }

  /**
   * @param challengeId desafío del pedido
   * @param baseRevision revisión del repositorio
   * @param snapshotSha256 hash del manifiesto
   * @param instruction instrucción del docente
   * @param snapshot archivos del manifiesto
   * @return SHA-256 de la representación canónica del pedido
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
      throw new IllegalStateException("No se pudo serializar la huella de autoría", exception);
    }
  }

  /**
   * @param snapshot archivos recibidos
   * @return rutas duplicadas encontradas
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
