package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotLevel;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchOp;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;

/**
 * Forma JSON de las operaciones del parche, con los nombres del contrato v1.
 * Se usa al guardar los turnos y las ediciones del docente.
 */
final class CopilotPatchOpJson {

  /** Clave JSON de un elemento que se identifica por clave. */
  private static final String KEY = "key";

  private CopilotPatchOpJson() {
  }

  // Un arreglo con la forma JSON de cada operación, en el orden recibido.
  static ArrayNode toJson(List<CopilotPatchOp> ops) {
    ArrayNode out = JsonNodeFactory.instance.arrayNode();
    for (CopilotPatchOp op : ops) {
      out.add(opToJson(op));
    }
    return out;
  }

  // Escribe los niveles del parche; la nota de referencia la pone el código.
  private static void putLevels(ObjectNode node, CopilotPatchOp.SetLevels o) {
    for (CopilotLevel level : CopilotLevel.values()) {
      CopilotPatchOp.LevelText text = o.of(level);
      if (text != null) {
        node.putObject(level.jsonKey()).put("behavior", text.behavior()).put("example", text.example());
      }
    }
  }

  private static ObjectNode opToJson(CopilotPatchOp op) {
    ObjectNode node = JsonNodeFactory.instance.objectNode();
    switch (op) {
      case CopilotPatchOp.SetScope o -> {
        node.put("op", "set_scope");
        node.put("kind", o.kind().name());
        if (o.challengeId() == null) {
          node.putNull("challenge_id");
        } else {
          node.put("challenge_id", o.challengeId().toString());
        }
        node.put("own_rubric", o.ownRubric());
      }
      case CopilotPatchOp.UpsertDimension o -> {
        node.put("op", "upsert_dimension");
        node.put(KEY, o.key());
        putIfPresent(node, "name", o.name());
        if (o.weight() != null) {
          node.put("weight", o.weight());
        }
        putIfPresent(node, "description", o.description());
      }
      case CopilotPatchOp.SetLevels o -> {
        node.put("op", "set_levels");
        node.put(KEY, o.key());
        putLevels(node, o);
      }
      case CopilotPatchOp.RemoveDimension o -> {
        node.put("op", "remove_dimension");
        node.put(KEY, o.key());
      }
      case CopilotPatchOp.SetTeacherPrompt o -> {
        node.put("op", "set_teacher_prompt");
        node.put("text", o.text());
      }
      case CopilotPatchOp.SelectSkill o -> {
        node.put("op", "select_skill");
        node.put(KEY, o.key());
      }
      case CopilotPatchOp.AttachSkillMarkdown o -> {
        node.put("op", "attach_skill_markdown");
        node.put("name", o.name());
        node.put("markdown", o.markdown());
      }
      case CopilotPatchOp.RemoveSkill o -> {
        node.put("op", "remove_skill");
        putIfPresent(node, KEY, o.key());
        putIfPresent(node, "name", o.name());
      }
      case CopilotPatchOp.RequestCases o -> {
        node.put("op", "request_cases");
        ArrayNode cases = node.putArray("cases");
        for (CopilotPatchOp.CaseRequest request : o.cases()) {
          ObjectNode target = cases.addObject();
          ObjectNode targets = target.putObject("targets");
          for (Map.Entry<String, Integer> entry : CopilotDraftJson.sortedEntries(request.targets())) {
            targets.put(entry.getKey(), entry.getValue());
          }
        }
      }
      case CopilotPatchOp.SetCaseNote o -> {
        node.put("op", "set_case_note");
        node.put("case", o.caseIndex());
        node.put(KEY, o.key());
        node.put("score", o.score());
      }
      case CopilotPatchOp.ConfirmCaseNotes o -> {
        node.put("op", "confirm_case_notes");
        node.put("case", o.caseIndex());
      }
      case CopilotPatchOp.SkipRehearsal o -> {
        node.put("op", "skip_rehearsal");
        node.put("case", o.caseIndex());
      }
      case CopilotPatchOp.ApproveSummary o -> node.put("op", "approve_summary");
      case CopilotPatchOp.SetGuideMode o -> {
        node.put("op", "set_guide_mode");
        node.put("mode", o.mode().name());
        putIfPresent(node, "lang", o.lang());
      }
      case CopilotPatchOp.SetSkillsDecision o -> {
        node.put("op", "set_skills_decision");
        if (o.decision() == SkillsDecision.INHERIT) {
          node.put("inherit", true);
        } else {
          node.put("use_skills", o.useSkills());
        }
      }
    }
    return node;
  }

  private static void putIfPresent(ObjectNode node, String field, String value) {
    if (value != null) {
      node.put(field, value);
    }
  }
}
