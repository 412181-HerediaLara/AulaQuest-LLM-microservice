package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

/** Qué cambia una versión de política contra la que rige (MOD-H10b): umbrales,
 * severidad por categoría del proveedor y severidad por categoría del corpus.
 * Dominio puro. */
public final class PolicyDiff {

  /** Qué parte de la política cambió. */
  public enum Kind { THRESHOLD, PROVIDER_CATEGORY, CORPUS_CATEGORY }

  /** Un cambio; sin texto de mensajes.
   * @param kind parte de la política
   * @param key clave, por ejemplo {@code omni-moderation.media}
   * @param from valor vigente, nulo si la clave es nueva
   * @param to valor de la versión, nulo si la clave sale */
  public record Change(Kind kind, String key, String from, String to) {
  }

  private PolicyDiff() { }

  /** @param target versión que se quiere activar
   * @param active la que rige, vacía si rige el application.yml (sin cambios que mostrar)
   * @return los cambios, ordenados por parte y clave; vacío si no hay con qué comparar */
  public static List<Change> between(PolicyRecord target, Optional<PolicyRecord> active) {
    List<Change> changes = new ArrayList<>();
    if (active.isEmpty()) {
      return changes;
    }
    PolicyRecord current = active.get();
    thresholds(changes, target.policy().thresholds(), current.policy().thresholds());
    nested(changes, target.policy().categories(), current.policy().categories());
    flat(changes, Kind.CORPUS_CATEGORY, "", names(target.corpus().policy()),
        names(current.corpus().policy()));
    return changes;
  }

  private static void thresholds(
      List<Change> changes,
      Map<String, SeverityThresholds> target,
      Map<String, SeverityThresholds> current) {
    for (String provider : keys(target, current)) {
      SeverityThresholds to = target.get(provider);
      SeverityThresholds from = current.get(provider);
      add(changes, Kind.THRESHOLD, provider + ".media",
          from == null ? null : String.valueOf(from.media()),
          to == null ? null : String.valueOf(to.media()));
      add(changes, Kind.THRESHOLD, provider + ".alta",
          from == null ? null : String.valueOf(from.alta()),
          to == null ? null : String.valueOf(to.alta()));
    }
  }

  private static void nested(
      List<Change> changes,
      Map<String, Map<String, ModerationSeverity>> target,
      Map<String, Map<String, ModerationSeverity>> current) {
    for (String provider : keys(target, current)) {
      flat(changes, Kind.PROVIDER_CATEGORY, provider + ".",
          names(target.getOrDefault(provider, Map.of())),
          names(current.getOrDefault(provider, Map.of())));
    }
  }

  private static void flat(
      List<Change> changes,
      Kind kind,
      String prefix,
      Map<String, String> target,
      Map<String, String> current) {
    for (String key : keys(target, current)) {
      add(changes, kind, prefix + key, current.get(key), target.get(key));
    }
  }

  private static void add(List<Change> changes, Kind kind, String key, String from, String to) {
    if (from == null ? to != null : !from.equals(to)) {
      changes.add(new Change(kind, key, from, to));
    }
  }

  private static Map<String, String> names(Map<String, ModerationSeverity> severities) {
    Map<String, String> names = new HashMap<>();
    severities.forEach((key, severity) -> names.put(key, severity.wire()));
    return names;
  }

  private static TreeSet<String> keys(Map<String, ?> first, Map<String, ?> second) {
    TreeSet<String> keys = new TreeSet<>(first.keySet());
    keys.addAll(second.keySet());
    return keys;
  }
}
