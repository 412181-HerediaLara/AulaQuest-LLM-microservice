package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusAuditEntry;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCategoryCount;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusDataset;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusFilter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusPage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusSuggestion;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistencia del corpus de moderación editable (MOD-H09). */
public interface ModerationCorpusPort {

  /** Toma el candado de escritura del corpus hasta el fin de la transacción.
   * @return la versión que producirá el cambio: la vigente más uno */
  int lockForWrite();

  /** @return la versión vigente del corpus (1 es la semilla) */
  int currentVersion();

  /** @param filter filtros del listado
   * @param page número de página, desde 0
   * @param size casos por página
   * @return la página pedida */
  CorpusPage list(CorpusFilter filter, int page, int size);

  /** @param id identificador del caso
   * @return el caso, si existe */
  Optional<CorpusCase> find(UUID id);

  /** @return todos los casos del golden set */
  List<CorpusCase> golden();

  /** @param dataset set a contar
   * @param category categoría a contar
   * @return cantidad de casos de esa categoría en ese set */
  long countByCategory(CorpusDataset dataset, String category);

  /** @return la próxima referencia libre del set de calibración (c-061...) */
  String nextCalibrationRef();

  /** @return la próxima referencia libre del golden set (g-101...) */
  String nextGoldenRef();

  /** @param corpusCase caso nuevo, sin id
   * @return el caso guardado, con id */
  CorpusCase insert(CorpusCase corpusCase);

  /** @param corpusCase caso con los datos nuevos
   * @return el caso guardado */
  CorpusCase update(CorpusCase corpusCase);

  /** @param id caso a borrar */
  void delete(UUID id);

  /** @param entry cambio a dejar en la auditoría */
  void audit(CorpusAuditEntry entry);

  /** @param dataset set a exportar
   * @return todos sus casos, en orden de referencia */
  List<CorpusCase> all(CorpusDataset dataset);

  /** @param normalizedQuery texto ya normalizado, solo letras, números y espacios
   * @param limit cantidad máxima de sugerencias
   * @return casos que contienen el texto, calibración primero */
  List<CorpusSuggestion> suggest(String normalizedQuery, int limit);

  /** @return la cantidad de casos de cada categoría en cada set */
  List<CorpusCategoryCount> categoryCounts();
}
