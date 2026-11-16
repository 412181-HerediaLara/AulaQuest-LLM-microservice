package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenCasesBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

/** Escribe un bundle con la forma pública (snake_case) que leen la UI, el modo
 * C y la confirmación. Sin ids internos, revisiones, estados ni checksums. */
public final class RubricBundleJson {
  /** Fábrica de nodos. */
  private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

  private RubricBundleJson() {
  }

  /** @param bundle bundle validado
   * @return el bundle en JSON */
  public static ObjectNode write(RubricBundle bundle) {
    ObjectNode root = NODES.objectNode();
    root.put("schema_version", RubricBundle.SCHEMA_VERSION);
    var dimensions = root.putArray("dimensions");
    bundle.dimensions().forEach(d -> dimensions.add(dimension(d)));
    var cases = root.putArray("golden_cases");
    bundle.goldenCases().forEach(c -> cases.add(goldenCase(c, bundle.keys())));
    provenance(root, bundle.provenance());
    return root;
  }

  /** @param bundle casos validados de una rúbrica publicada
   * @param keys claves de esa rúbrica, en orden
   * @return los casos en JSON, sin dimensiones */
  public static ObjectNode writeCases(GoldenCasesBundle bundle, List<String> keys) {
    ObjectNode root = NODES.objectNode();
    root.put("schema_version", RubricBundle.SCHEMA_VERSION);
    var cases = root.putArray("golden_cases");
    bundle.goldenCases().forEach(c -> cases.add(goldenCase(c, keys)));
    provenance(root, bundle.provenance());
    return root;
  }

  private static void provenance(ObjectNode root, RubricBundle.Provenance source) {
    if (source != null) {
      var provenance = root.putObject("provenance");
      provenance.put("origin", source.origin() == null ? null : source.origin().name());
      provenance.put("generator_version", source.generatorVersion());
      provenance.put("model", source.model());
    }
  }

  private static ObjectNode dimension(RubricDimensionSpec spec) {
    ObjectNode node = NODES.objectNode();
    node.put("key", spec.key());
    node.put("name", spec.name());
    node.put("weight", spec.weight());
    node.put("description", spec.description());
    var levels = node.putObject("levels");
    levels.set("low", level(spec.anchors().low()));
    levels.set("medium", level(spec.anchors().medium()));
    levels.set("high", level(spec.anchors().high()));
    return node;
  }

  private static ObjectNode level(RubricAnchor anchor) {
    ObjectNode node = NODES.objectNode();
    node.put("behavior", anchor.behavior());
    node.put("example", anchor.example());
    node.put("reference_score", anchor.referenceScore());
    return node;
  }

  private static ObjectNode goldenCase(ProposedGoldenCase item, List<String> keys) {
    ObjectNode node = NODES.objectNode();
    node.put("level_hint", item.targetLevel());
    var transcript = node.putArray("transcript");
    item.transcript().forEach(t -> transcript.addObject().put("role", t.role()).put("content", t.content()));
    var scores = node.putObject("reference_scores");
    keys.forEach(k -> scores.put(k, item.referenceScores().get(k)));
    var reasons = node.putObject("score_justifications");
    keys.forEach(k -> reasons.put(k, item.scoreJustifications().get(k)));
    if (!item.rehearsalScores().isEmpty()) {
      var rehearsal = node.putObject("rehearsal_scores");
      keys.forEach(k -> rehearsal.put(k, item.rehearsalScores().get(k)));
    }
    return node;
  }
}
