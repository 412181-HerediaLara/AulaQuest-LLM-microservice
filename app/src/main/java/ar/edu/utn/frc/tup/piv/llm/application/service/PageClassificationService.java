package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagPageRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageClassification;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageClassifier;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageSignals;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagPage;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Clasifica las páginas de un material recién extraído y las persiste
 * (HU #3989, tarea 3990). Separa el wiring de la heurística pura
 * ({@link PageClassifier}) y concentra la persistencia en un solo lugar. */
@Service
public class PageClassificationService {

  /** Clasificador heurístico configurado. */
  private final PageClassifier pageClassifier;
  /** Persistencia de las páginas clasificadas. */
  private final RagPageRepository pages;

  /** @param pageClassifierParam clasificador heurístico configurado
   * @param pagesParam repositorio de páginas clasificadas */
  @org.springframework.beans.factory.annotation.Autowired
  public PageClassificationService(
      PageClassifier pageClassifierParam, RagPageRepository pagesParam) {
    this.pageClassifier = pageClassifierParam;
    this.pages = pagesParam;
  }

  /** Constructor de conveniencia para contextos que solo clasifican sin
   * persistir (p.ej. pruebas unitarias de la heurística).
   * @param pageClassifierParam clasificador heurístico configurado */
  public PageClassificationService(PageClassifier pageClassifierParam) {
    this(pageClassifierParam, RagPageRepository.noop());
  }

  /** Clasifica y persiste las páginas de un documento, reemplazando las
   * anteriores (una reindexación no acumula filas obsoletas).
   * @param documentId documento recién indexado
   * @param pagesList páginas extraídas, en orden
   * @return las páginas clasificadas */
  public List<RagPage> classifyAndPersist(UUID documentId, List<ExtractedPage> pagesList) {
    List<RagPage> classified = classify(pagesList);
    persist(documentId, classified);
    return classified;
  }

  /** @param documentId documento cuyas páginas se persisten
   * @param classified páginas clasificadas a persistir */
  public void persist(UUID documentId, List<RagPage> classified) {
    pages.replaceAll(documentId, classified);
  }

  /** @param pagesList páginas extraídas, en orden
   * @return una página clasificada por cada página de entrada */
  public List<RagPage> classify(List<ExtractedPage> pagesList) {
    if (pagesList == null) {
      return List.of();
    }
    List<RagPage> classified = new ArrayList<>(pagesList.size());
    for (ExtractedPage page : pagesList) {
      classified.add(classify(page));
    }
    return classified;
  }

  private RagPage classify(ExtractedPage page) {
    PageSignals signals = page.signals() == null ? PageSignals.NONE : page.signals();
    String text = page.text() == null ? "" : page.text();
    PageEvidence evidence =
        PageEvidence.fromText(
            page.pageNumber(),
            text,
            signals.imageAreaRatio(),
            signals.hasTables(),
            signals.hasDiagram());
    PageClassification classification = pageClassifier.classify(evidence);
    return RagPage.of(classification, text.length(), signals.imageAreaRatio());
  }
}
