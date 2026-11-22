package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyTurnResult;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Guarda en la sesión el resultado de un turno de casos: el borrador y el
 * estado de cada caso.
 */
final class CopilotCaseApplier {

  /** Sesiones y turnos. */
  private final CopilotSessionStore store;
  /** Reloj del sistema. */
  private final Clock clock;

  CopilotCaseApplier(CopilotSessionStore storeParam, Clock clockParam) {
    this.store = storeParam;
    this.clock = clockParam;
  }

  // Aplica los casos nuevos: borrador, estado de cada caso (TO_REVIEW, sin
  // ensayo) y la revisión. No suma turn_count. Si la revisión cambió, reaplica
  // una vez sobre la vigente si el borrador sigue igual. Un turno que no
  // terminó anota cuántos casos dejó, para que el reintento no los repita.
  boolean applyGenerated(CopilotSession session, CopilotTurn turn, List<JsonNode> produced,
      List<ProposedGoldenCase.Generation> generations, boolean complete, boolean retry) {
    JsonNode bundle = session.bundleDraft();
    int first = CopilotBundleView.goldenCasesOf(bundle).size();
    CopilotDraftMeta meta = CopilotDraftJson.metaOf(session.draftMeta());
    List<CaseStatus> statuses = alignedTo(meta.caseStatus(), first);
    for (int k = 0; k < produced.size(); k++) {
      CaseStatus initial = CaseStatus.initial(first + k);
      statuses.add(new CaseStatus(initial.index(), initial.status(), initial.rehearsal(), initial.rehearsalScores(),
          generations.get(k)));
    }
    ObjectNode metaJson = metaJson(meta, statuses, session);
    CopilotCaseProgress.record(metaJson, turn.id(), produced.size(), complete);
    var outcome = store.applyTurnResult(new ApplyTurnResult(session.organizationId(), session.courseCohortId(),
        session.id(), session.revision(), complete ? turn.id() : null, null,
        CopilotBundleView.withCases(bundle, produced), metaJson, null, clock.instant()));
    if (outcome instanceof ApplyOutcome.Applied) {
      return true;
    }
    if (outcome instanceof ApplyOutcome.RevisionConflict && !retry) {
      Optional<CopilotSession> latest = latestOf(session);
      if (latest.isPresent() && CopilotBundleView.sameDraft(bundle, latest.get().bundleDraft())) {
        return applyGenerated(latest.get(), turn, produced, generations, complete, true);
      }
    }
    return false;
  }

  // Escribe las notas del ensayo y el detalle del equipo solo en el estado de
  // cada caso. El bundle no cambia.
  boolean applyRehearsal(CopilotSession session, CopilotTurn turn, Map<Integer, CopilotTeamRehearsal.Result> results,
      boolean complete, boolean retry) {
    JsonNode bundle = session.bundleDraft();
    int count = CopilotBundleView.goldenCasesOf(bundle).size();
    CopilotDraftMeta meta = CopilotDraftJson.metaOf(session.draftMeta());
    List<CaseStatus> statuses = alignedTo(meta.caseStatus(), count);
    results.forEach((index, result) -> {
      CaseStatus old = statuses.get(index);
      statuses.set(index, new CaseStatus(index, old.status(), RehearsalState.DONE, result.scores(),
          old.generation(), result.detail()));
    });
    var outcome = store.applyTurnResult(new ApplyTurnResult(session.organizationId(), session.courseCohortId(),
        session.id(), session.revision(), complete ? turn.id() : null, null, null, metaJson(meta, statuses, session),
        null, clock.instant()));
    if (outcome instanceof ApplyOutcome.Applied) {
      return true;
    }
    if (outcome instanceof ApplyOutcome.RevisionConflict && !retry) {
      Optional<CopilotSession> latest = latestOf(session);
      if (latest.isPresent() && CopilotBundleView.goldenCasesOf(bundle)
          .equals(CopilotBundleView.goldenCasesOf(latest.get().bundleDraft()))) {
        return applyRehearsal(latest.get(), turn, results, complete, true);
      }
    }
    return false;
  }

  private Optional<CopilotSession> latestOf(CopilotSession session) {
    return store.find(session.organizationId(), session.courseCohortId(), session.id());
  }

  // El draftMeta con los estados nuevos; lo demás queda como estaba.
  private static ObjectNode metaJson(CopilotDraftMeta meta, List<CaseStatus> statuses, CopilotSession session) {
    return CopilotDraftJson.toJson(new CopilotDraftMeta(statuses, meta.skillsDecision(), meta.summaryApproved(),
        meta.ownRubric(), meta.edits(), meta.guide()), session.draftMeta(), List.of());
  }

  // La lista de estados alineada con los casos: la existente hasta count, y
  // NONE/TO_REVIEW para lo que falte.
  private static List<CaseStatus> alignedTo(List<CaseStatus> existing, int count) {
    List<CaseStatus> out = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      out.add(i < existing.size() && existing.get(i).index() == i ? existing.get(i) : CaseStatus.initial(i));
    }
    return out;
  }
}
