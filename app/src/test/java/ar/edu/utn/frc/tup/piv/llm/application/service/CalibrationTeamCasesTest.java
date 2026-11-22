package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort.TeamPrompts;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationTeamCasesTest {
  private final CalibrationRunExecutionPort runs = mock(CalibrationRunExecutionPort.class);
  private final CalibrationTeamCases cases = new CalibrationTeamCases(mock(CalibrationCaseEvaluator.class),
      mock(CalibrationEvaluationPrompts.class), new ObjectMapper(), runs);
  private final UUID runId = UUID.randomUUID();
  private final CalibrationCase item = new CalibrationCase(UUID.randomUUID(), null, null, Map.of(), Map.of());

  @Test
  void savesWhatTheTeamReadWithTheRunAndFlagsTheFirstCase() {
    var prompts = new TeamPrompts("sha", "texto", "sha-arbitro", "texto del árbitro");

    cases.savePrompts(runId, item, true, prompts);

    verify(runs).saveTeamPrompts(runId, item.id(), prompts, true);
  }

  @Test
  void aCaseWithoutRecordedPromptsSavesNothing() {
    cases.savePrompts(runId, item, true, null);

    verify(runs, never()).saveTeamPrompts(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
  }
}
