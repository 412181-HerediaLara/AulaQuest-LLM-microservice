package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Decide si un fragmento visual repite a otro por identidad determinística
 * (SDD 09, D4/P4). No borra por similitud: los casi duplicados se reportan. */
public final class VisualChunkDeduplicator {

  /** Similitud de contenido para reportar un casi duplicado. */
  private static final double NEAR_DUPLICATE_THRESHOLD = 0.95;

  private VisualChunkDeduplicator() { }

  /** Resultado de evaluar un candidato.
   * @param outcome qué hacer con el candidato
   * @param removeIds copias que deben retirarse antes de agregarlo
   * @param nearDuplicate si se parece a otro sin cumplir la identidad */
  public record Decision(Outcome outcome, List<UUID> removeIds, boolean nearDuplicate) { }

  /** Qué hacer con el candidato. */
  public enum Outcome {
    /** No hay duplicado: se agrega. */
    ADD,
    /** Repite la huella o una identidad de igual o mayor tamaño: se descarta. */
    DROP
  }

  /** Fragmento visual candidato a indexar.
   * @param documentId documento dueño
   * @param pageNumber página de origen
   * @param pageType tipo de página visual
   * @param figureTitle título de la figura, o {@code null}
   * @param content contenido del candidato */
  public record Candidate(
      UUID documentId, int pageNumber, String pageType, String figureTitle, String content) { }

  /** Decide si el candidato repite a un fragmento ya indexado (SDD 09, D4).
   * @param chunks fragmentos ya agregados
   * @param titles títulos de figura por id de fragmento
   * @param candidate fragmento visual candidato
   * @return la decisión y los ids de copias a retirar */
  public static Decision decide(
      List<DocumentChunk> chunks, Map<UUID, String> titles, Candidate candidate) {
    UUID documentId = candidate.documentId();
    int pageNumber = candidate.pageNumber();
    String pageType = candidate.pageType();
    String figureTitle = candidate.figureTitle();
    String content = candidate.content();
    String fingerprint = fingerprint(content);
    List<UUID> identityMatches = identityMatches(chunks, titles, documentId, pageNumber, pageType,
        figureTitle);
    boolean repeatedContent =
        chunks.stream().anyMatch(chunk -> fingerprint.equals(fingerprint(chunk.contentText())));
    if (repeatedContent) {
      return new Decision(Outcome.DROP, List.of(), false);
    }
    if (!identityMatches.isEmpty()) {
      long existing = identityMatches.stream()
          .mapToLong(id -> size(chunks, id))
          .max()
          .orElse(0);
      if (content.length() <= existing) {
        return new Decision(Outcome.DROP, List.of(), false);
      }
      return new Decision(Outcome.ADD, identityMatches, false);
    }
    boolean near = chunks.stream().anyMatch(chunk -> {
      String other = chunk.contentText();
      return other != null && !fingerprint(other).equals(fingerprint)
          && similarity(content, other) > NEAR_DUPLICATE_THRESHOLD;
    });
    return new Decision(Outcome.ADD, List.of(), near);
  }

  private static long size(List<DocumentChunk> chunks, UUID id) {
    return chunks.stream()
        .filter(chunk -> chunk.id().equals(id))
        .mapToLong(chunk -> chunk.contentText() == null ? 0 : chunk.contentText().length())
        .max()
        .orElse(0);
  }

  private static List<UUID> identityMatches(
      List<DocumentChunk> chunks,
      Map<UUID, String> titles,
      UUID documentId,
      int pageNumber,
      String pageType,
      String figureTitle) {
    if (figureTitle == null || figureTitle.isBlank()) {
      return List.of();
    }
    String identity = identityKey(documentId, pageNumber, pageType, figureTitle);
    List<UUID> matches = new ArrayList<>();
    for (DocumentChunk chunk : chunks) {
      if (identity.equals(identityKey(chunk.documentId(), chunk.pageNumber(), chunk.pageType(),
          titles.get(chunk.id())))) {
        matches.add(chunk.id());
      }
    }
    return matches;
  }

  private static String identityKey(
      UUID documentId, int pageNumber, String pageType, String figureTitle) {
    if (figureTitle == null || figureTitle.isBlank()) {
      return "";
    }
    return documentId + "|" + pageNumber + "|" + pageType + "|" + normalize(figureTitle);
  }

  /** @param content texto visual
   * @return huella estable del contenido normalizado */
  static String fingerprint(String content) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of()
          .formatHex(digest.digest(normalize(content).getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException("SHA-256 no disponible", missing);
    }
  }

  private static String normalize(String text) {
    return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
  }

  private static double similarity(String left, String right) {
    Set<String> a = words(left);
    Set<String> b = words(right);
    if (a.isEmpty() || b.isEmpty()) {
      return 0.0;
    }
    Set<String> intersection = new HashSet<>(a);
    intersection.retainAll(b);
    Set<String> union = new HashSet<>(a);
    union.addAll(b);
    return (double) intersection.size() / union.size();
  }

  private static Set<String> words(String text) {
    Set<String> words = new HashSet<>();
    for (String word : normalize(text).split(" ")) {
      if (!word.isBlank()) {
        words.add(word);
      }
    }
    return words;
  }
}
