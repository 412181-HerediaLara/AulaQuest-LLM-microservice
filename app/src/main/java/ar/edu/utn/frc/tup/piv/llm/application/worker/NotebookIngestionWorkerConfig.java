package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlDocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma los lectores de {@link NotebookIngestionWorker}: sin este bean la
 * aplicación no arranca con el cuaderno encendido. Solo existe con el
 * cuaderno encendido, igual que el worker. */
@Configuration
@ConditionalOnProperty(prefix = "llm.agent.notebook", name = "enabled", havingValue = "true")
public class NotebookIngestionWorkerConfig {

  /** @param pages lector de páginas web, si está habilitado
   * @param videos lector de videos, si está habilitado
   * @param html lector de archivos y notas HTML
   * @return lectores de páginas, videos y HTML del cuaderno */
  @Bean
  public NotebookIngestionWorker.Extractors notebookIngestionExtractors(
      ObjectProvider<UrlExtractionPort> pages,
      ObjectProvider<VideoTranscriptPort> videos,
      HtmlDocumentExtractionPort html) {
    return new NotebookIngestionWorker.Extractors(pages, videos, html);
  }
}
