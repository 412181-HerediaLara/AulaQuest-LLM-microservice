package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

/** Pasa un bundle validado a las entradas de los servicios del armado manual,
 * que vuelven a validar lo suyo (pack, casos y publicación). */
final class BundleResources {
  /** Fábrica de nodos. */
  private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

  private BundleResources() {
  }

  /** @param name nombre del pack
   * @param bundle bundle validado
   * @return el borrador del pack con sus dimensiones y anclas */
  static CourseRubricPackService.PackInput pack(String name, RubricBundle bundle) {
    return new CourseRubricPackService.PackInput(name, bundle.dimensions().stream()
        .map(spec -> dimension(spec)).toList());
  }

  /** @param bundle bundle validado
   * @return los casos del golden set, en orden */
  static List<GoldenSetCaseInput> cases(RubricBundle bundle) {
    String origin = bundle.provenance() == null || bundle.provenance().origin() == null ? null
        : bundle.provenance().origin().name();
    return cases(bundle.goldenCases(), bundle.keys(), origin);
  }

  /** @param cases casos validados contra las claves
   * @param keys claves del pack, en orden
   * @param origin quién escribió los casos
   * @return los casos del golden set, en orden */
  static List<GoldenSetCaseInput> cases(List<ProposedGoldenCase> cases, List<String> keys, String origin) {
    return cases.stream().map(c -> goldenCase(c, keys, origin)).toList();
  }

  private static RubricDraftService.DimensionCustomInput dimension(RubricDimensionSpec spec) {
    return new RubricDraftService.DimensionCustomInput(spec.key(), spec.name(), spec.description(),
        spec.anchors() == null ? RubricDraftService.Anchors.none()
            : new RubricDraftService.Anchors(anchor(spec.anchors().low()), anchor(spec.anchors().medium()),
                anchor(spec.anchors().high())), spec.weight());
  }

  private static RubricDraftService.Anchor anchor(RubricAnchor anchor) {
    return new RubricDraftService.Anchor(anchor.behavior(), anchor.referenceScore(), anchor.example());
  }

  private static GoldenSetCaseInput goldenCase(ProposedGoldenCase item, List<String> keys, String origin) {
    ArrayNode transcript = NODES.arrayNode();
    item.transcript().forEach(t -> transcript.addObject().put("role", t.role()).put("content", t.content()));
    ObjectNode scores = NODES.objectNode();
    ObjectNode reasons = NODES.objectNode();
    keys.forEach(key -> {
      scores.put(key, item.referenceScores().get(key));
      reasons.put(key, item.scoreJustifications().get(key));
    });
    ObjectNode metadata = NODES.objectNode().put("origin", origin).put("level_hint", item.targetLevel());
    ObjectNode rehearsal = null;
    if (!item.rehearsalScores().isEmpty()) {
      rehearsal = NODES.objectNode();
      for (String key : keys) {
        rehearsal.put(key, item.rehearsalScores().get(key));
      }
    }
    return new GoldenSetCaseInput(transcript, null, metadata, null, scores, reasons, null, rehearsal, null);
  }
}
