package ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProblemDetailsFactory;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ContextMessageRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationCorpusCasePatchRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationCorpusCaseRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationCorpusCaseResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationCorpusCategoriesResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationCorpusSuggestionsResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationCorpusService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.UpdateCorpusCaseCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCategories;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCategoryCount;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusDataset;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Traduce entre los DTO del corpus (snake_case, LOW/MEDIUM/HIGH) y el
 * dominio (BAJA/MEDIA/ALTA). */
public final class ModerationCorpusApiMapper {

  private ModerationCorpusApiMapper() { }

  /** @param wire LOW, MEDIUM o HIGH; {@code null} si no se filtra
   * @return la severidad, o {@code null}
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     400 si no es una severidad del cable */
  public static ModerationSeverity severity(String wire) {
    if (wire == null) {
      return null;
    }
    for (ModerationSeverity severity : ModerationSeverity.values()) {
      if (severity.wire().equals(wire)) {
        return severity;
      }
    }
    throw ProblemDetailsFactory.invalidFields(
        "severity must be LOW, MEDIUM or HIGH",
        List.of(
            ProblemDetailsFactory.validationError(
                "severity", LlmErrorCode.VALIDATION_INVALID_VALUE)));
  }

  /** @param name CALIBRATION o GOLDEN; {@code null} si no se filtra
   * @return el set, o {@code null}
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     400 si no es un set del corpus */
  public static CorpusDataset dataset(String name) {
    if (name == null) {
      return null;
    }
    try {
      return CorpusDataset.valueOf(name);
    } catch (IllegalArgumentException e) {
      throw ProblemDetailsFactory.invalidFields(
          "dataset must be CALIBRATION or GOLDEN",
          List.of(
              ProblemDetailsFactory.validationError(
                  "dataset", LlmErrorCode.VALIDATION_INVALID_VALUE)),
          e);
    }
  }

  /** @param messages contexto recibido, puede ser {@code null}
   * @return el contexto del dominio; vacío si no vino */
  public static List<CorpusContextMessage> context(
      List<ContextMessageRequest> messages) {
    if (messages == null) {
      return List.of();
    }
    return messages.stream()
        .map(m -> new CorpusContextMessage(m.position(), m.senderId(), m.text()))
        .toList();
  }

  /** @param label etiquetado recibido en un alta
   * @return el etiquetado del dominio */
  public static CorpusCase.Label label(ModerationCorpusCaseRequest.Labeling label) {
    return new CorpusCase.Label(label.category(),
        severity(label.expectedSeverity()), label.expectedBlock(),
        Boolean.TRUE.equals(label.doubtful()), label.notes(), null);
  }

  /** @param label etiquetado recibido en una edición, puede ser {@code null}
   * @return los campos a cambiar; todos {@code null} si no vino nada */
  public static UpdateCorpusCaseCommand.LabelPatch patch(
      ModerationCorpusCasePatchRequest.LabelingPatch label) {
    if (label == null) {
      return new UpdateCorpusCaseCommand.LabelPatch(null, null, null, null, null);
    }
    return new UpdateCorpusCaseCommand.LabelPatch(label.category(),
        severity(label.expectedSeverity()), label.expectedBlock(),
        label.doubtful(), label.notes());
  }

  /** @param corpusCase caso del dominio
   * @return el caso como lo ve el ADMIN */
  public static ModerationCorpusCaseResponse toResponse(CorpusCase corpusCase) {
    CorpusCase.Label label = corpusCase.label();
    return new ModerationCorpusCaseResponse(corpusCase.id(),
        corpusCase.caseRef(), corpusCase.dataset().name(),
        corpusCase.candidate(),
        corpusCase.context().stream()
            .map(m -> new ContextMessageRequest(m.position(), m.senderId(),
                m.text()))
            .toList(),
        new ModerationCorpusCaseResponse.LabelView(label.category(),
            label.severity().wire(), label.block(), label.doubtful(),
            label.notes(),
            label.secondAnnotation() == null
                ? null : label.secondAnnotation().wire()));
  }

  /** Una línea por caso, con el mismo formato de los archivos del corpus
   * (severidad BAJA/MEDIA/ALTA): sirve para versionar el baseline del CI.
   * @param cases casos a exportar
   * @return el contenido del archivo {@code .jsonl} */
  public static String toJsonl(List<CorpusCase> cases) {
    StringBuilder out = new StringBuilder();
    for (CorpusCase c : cases) {
      ObjectNode line = JsonNodeFactory.instance.objectNode();
      line.put("id", c.caseRef());
      line.put("candidate", c.candidate());
      var context = line.putArray("context");
      for (CorpusContextMessage m : c.context()) {
        context.addObject().put("position", m.position())
            .put("sender_id", m.senderId()).put("text", m.text());
      }
      line.put("expected_severity", c.label().severity().name());
      line.put("expected_block", c.label().block());
      line.put("category", c.label().category());
      line.put("doubtful", c.label().doubtful());
      if (c.label().secondAnnotation() != null) {
        line.put("second_annotation", c.label().secondAnnotation().name());
      }
      if (c.label().notes() != null) {
        line.put("notes", c.label().notes());
      }
      out.append(line).append('\n');
    }
    return out.toString();
  }

  /** @param suggestions resultado del buscador
   * @return las sugerencias como las ve el ADMIN */
  public static ModerationCorpusSuggestionsResponse toSuggestions(
      ModerationCorpusService.Suggestions suggestions) {
    return new ModerationCorpusSuggestionsResponse(
        suggestions.cases().stream()
            .map(c -> new ModerationCorpusSuggestionsResponse.CaseSuggestion(
                c.id(), c.caseRef(), c.dataset().name(), c.category(),
                c.snippet()))
            .toList(),
        suggestions.categories());
  }

  /** @param counts casos de cada categoría con datos
   * @return las 12 categorías, con cero en las que no tienen casos */
  public static ModerationCorpusCategoriesResponse toCategories(
      List<CorpusCategoryCount> counts) {
    Map<String, CorpusCategoryCount> byName = counts.stream()
        .collect(Collectors.toMap(CorpusCategoryCount::category,
            Function.identity()));
    return new ModerationCorpusCategoriesResponse(CorpusCategories.names()
        .stream()
        .map(name -> {
          CorpusCategoryCount count = byName.get(name);
          return new ModerationCorpusCategoriesResponse.Item(name,
              CorpusCategories.severityOf(name).wire(),
              CorpusCategories.isProtected(name),
              count == null ? 0 : count.calibration(),
              count == null ? 0 : count.golden());
        })
        .toList());
  }
}
