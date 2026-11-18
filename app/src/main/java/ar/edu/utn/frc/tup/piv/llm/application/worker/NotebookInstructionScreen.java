package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionMetrics.NotebookGuardrail;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedTextScreen;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Capa F del cuaderno (SDD 19, F8): una fuente propia con instrucciones
 * para el modelo no se bloquea, porque solo alcanza al chat de su dueño; se
 * cuenta en métricas sin registrar su texto. */
final class NotebookInstructionScreen {
  /** Registro de diagnóstico; nunca incluye el texto de la fuente. */
  private static final Logger LOG = LoggerFactory.getLogger(NotebookInstructionScreen.class);

  /** Detecta instrucciones para el modelo dentro de un fragmento. */
  private final UntrustedTextScreen screen = new UntrustedTextScreen();
  /** Métricas de los guardarraíles del cuaderno. */
  private final AgentMentionMetrics metrics;

  /** @param metricsParam métricas de los guardarraíles del cuaderno */
  NotebookInstructionScreen(AgentMentionMetrics metricsParam) {
    this.metrics = metricsParam;
  }

  /** @param sourceId fuente leída
   * @param chunks sus fragmentos
   * @return cuántos traen instrucciones para el modelo */
  int count(UUID sourceId, List<DocumentChunk> chunks) {
    int suspect = (int) chunks.stream()
        .filter(chunk -> screen.hasEmbeddedInstructions(chunk.contentText())).count();
    if (suspect > 0) {
      metrics.recordNotebookGuardrail(NotebookGuardrail.SOURCE_INSTRUCTION_SUSPECT, suspect);
      LOG.info("Cuaderno: la fuente {} trae {} fragmentos con instrucciones", sourceId, suspect);
    }
    return suspect;
  }
}
