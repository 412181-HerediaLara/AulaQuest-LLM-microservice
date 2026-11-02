package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Lo pedido; las indicaciones libres son dato, nunca instrucciones.
 * @param kind tipo de evaluación
 * @param plan cantidad y proporciones por tipo y dificultad
 * @param scope documentos, páginas y tema de foco
 * @param instructions indicaciones libres, opcionales
 * @param seed semilla fija del sorteo de fragmentos
 */
public record GenerationSpec(
    GenerationKind kind, PlanRequest plan, MaterialScope scope, String instructions, long seed) {

  /**
   * Huella del contenido del pedido, sin la semilla: dos pedidos iguales dan la
   * misma huella aunque se hayan sorteado semillas distintas.
   *
   * @return SHA-256 en hexadecimal
   */
  public String fingerprint() {
    return fingerprint(false);
  }

  /**
   * Huella con los nombres anteriores al renombre ({@code SINGLE_WORD} y
   * {@code ESSAY}). Un pedido guardado antes la tiene; el replay la acepta
   * para no responder {@code idempotency_key_reused} a la misma clave.
   *
   * @return SHA-256 en hexadecimal, calculado con los nombres anteriores
   */
  public String legacyFingerprint() {
    return fingerprint(true);
  }

  private String fingerprint(boolean legacyNames) {
    StringBuilder canonical = new StringBuilder(kind.name()).append('|').append(plan.total());
    appendPercents(canonical, new TreeMap<>(plan.typePercent()), legacyNames);
    appendPercents(canonical, new TreeMap<>(plan.difficultyPercent()), legacyNames);
    // Solo con distribución: la huella de un pedido por porcentajes no cambia.
    plan.distribution()
        .forEach(
            row ->
                canonical
                    .append("|distribution:")
                    .append(row.type())
                    .append(':')
                    .append(row.easy())
                    .append(':')
                    .append(row.medium())
                    .append(':')
                    .append(row.hard())
                    .append(canonicalChoices(row.choices())));
    for (DocumentRange range : scope.documents()) {
      canonical
          .append("|doc:")
          .append(range.documentId())
          .append(':')
          .append(range.pageFrom())
          .append(':')
          .append(range.pageTo());
    }
    canonical
        .append("|focus:")
        .append(scope.focusTopic())
        .append("|instructions:")
        .append(instructions);
    return sha256(canonical.toString());
  }

  // Escritas a mano: la huella no puede depender de cómo se imprime el record.
  private static String canonicalChoices(List<ChoiceConfig> choices) {
    return choices.stream()
        .map(choice -> ":" + choice.options() + "/" + choice.correct())
        .collect(Collectors.joining());
  }

  private static void appendPercents(
      StringBuilder canonical, Map<? extends Enum<?>, Integer> percents, boolean legacyNames) {
    canonical.append('|');
    percents.forEach(
        (key, value) ->
            canonical
                .append(nameOf(key, legacyNames))
                .append('=')
                .append(value)
                .append(','));
  }

  private static String nameOf(Enum<?> key, boolean legacyNames) {
    if (legacyNames && key instanceof QuestionType type) {
      return type.legacyName();
    }
    return key.name();
  }

  private static String sha256(String text) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 no está disponible", e);
    }
  }
}
