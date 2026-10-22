package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Arma la respuesta del golden set asistido con la misma forma que la de
 * plantillas: cada caso queda listo para cargarse con el flujo de siempre. */
public final class AssistedProposalResponses {
  /** Autor que se muestra; al cargar el caso el servidor registra al docente. */
  public static final String AUTHOR = "Generador Asistido / LLM";
  /** Estado de revisión de una propuesta. */
  private static final String DRAFT = "DRAFT";

  private AssistedProposalResponses() {
  }

  /** @param job trabajo del golden set asistido
   * @param mapper lector y escritor JSON
   * @return la propuesta; sin casos hasta que termina */
  public static SyntheticProposalResponse from(AuthoringJob job, ObjectMapper mapper) {
    List<SyntheticCaseProposalResponse> items = new ArrayList<>();
    if (job.payload().result() != null) {
      GoldenSetProposalResult result = read(job.payload().result(), mapper);
      for (int i = 0; i < result.cases().size(); i++) {
        items.add(item(job.id(), i, result, mapper));
      }
    }
    return new SyntheticProposalResponse(job.id(), job.status().name(), items, job.payload().failureCode());
  }

  private static SyntheticCaseProposalResponse item(UUID jobId, int index, GoldenSetProposalResult result,
      ObjectMapper mapper) {
    ProposedGoldenCase proposed = result.cases().get(index);
    ArrayNode transcript = mapper.createArrayNode();
    for (int position = 0; position < proposed.transcript().size(); position++) {
      var turn = proposed.transcript().get(position);
      transcript.addObject().put("role", turn.role()).put("content", turn.content()).put("position", position);
    }
    ObjectNode context = mapper.createObjectNode().put("statement", result.challengeStatement());
    if (result.externalChallengeId() != null) {
      context.put("external_challenge_id", result.externalChallengeId());
    }
    var suggestion = new SyntheticCaseProposalResponse.Suggestion(proposed.targetLevel(), proposed.referenceScores(),
        proposed.scoreJustifications(), result.provenance().generatorVersion(), result.provenance().modelId());
    UUID id = UUID.nameUUIDFromBytes((jobId + "#" + index).getBytes(StandardCharsets.UTF_8));
    return new SyntheticCaseProposalResponse(id, transcript, context, AUTHOR, DRAFT, suggestion);
  }

  private static GoldenSetProposalResult read(String json, ObjectMapper mapper) {
    try {
      return mapper.readValue(json, GoldenSetProposalResult.class);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("El resultado guardado es ilegible", e);
    }
  }
}
