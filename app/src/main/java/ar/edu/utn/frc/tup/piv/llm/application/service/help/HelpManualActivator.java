package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSectionRef;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Activa un manual ya indexado y deja constancia de sus fallos. */
@Component
public final class HelpManualActivator {

  /** Mensaje cuando otra carga del mismo rol compite. */
  static final String CONFLICT_MESSAGE =
      "Hay otra carga en curso para este rol. Esperá a que termine y reintentá.";

  /** Largo máximo de failure_reason en la base. */
  private static final int MAX_REASON_CHARS = 500;

  /** Mensaje cuando la indexación fue descartada antes de activarse. */
  private static final String DISCARDED_MESSAGE =
      "La indexación fue descartada por falta de avance. Volvé a subir el manual.";

  /** Repositorio de manuales. */
  private final HelpManualRepositoryPort manualRepository;

  /** Guarda fragmentos y rutas al activar. */
  private final HelpManualContentStore contentStore;

  /** Plantilla de transacción. */
  private final TransactionTemplate transactionTemplate;

  /**
   * @param manualRepositoryParam repositorio de manuales
   * @param contentStoreParam fragmentos y rutas del manual
   * @param transactionManagerParam gestor de transacciones
   */
  public HelpManualActivator(
      HelpManualRepositoryPort manualRepositoryParam,
      HelpManualContentStore contentStoreParam,
      PlatformTransactionManager transactionManagerParam) {
    this.manualRepository = manualRepositoryParam;
    this.contentStore = contentStoreParam;
    this.transactionTemplate = new TransactionTemplate(transactionManagerParam);
  }

  // Alta atómica: si un paso falla, no queda el manual ni sus imágenes a medias.
  <T> T inTransaction(Supplier<T> work) {
    return transactionTemplate.execute(status -> work.get());
  }

  // Reemplazo atómico: el manual anterior sigue activo si cualquier paso falla.
  void activate(HelpManual manual, int pageCount, List<HelpManualChunk> chunks,
      List<HelpParsedFeature> parsedFeatures, UUID uploadedBy) {
    Instant now = Instant.now();
    try {
      transactionTemplate.executeWithoutResult(status -> {
        manualRepository.deleteSuperseded(manual.audience(), manual.organizationId(), manual.id());
        // Si el reaper ya la dio por fallida, no puede activarse y se revierte el borrado.
        if (manualRepository.activateIfIndexing(manual.id(), now) == 0) {
          throw new HelpManualConflictException(DISCARDED_MESSAGE);
        }
        contentStore.saveChunks(chunks);
        manualRepository.updateCounts(manual.id(), pageCount, chunks.size());
        // Las rutas son de plataforma: un manual de organización no las escribe.
        if (manual.scope() == HelpScope.PLATFORM) {
          contentStore.upsertRoutes(manual.audience(), parsedFeatures, uploadedBy);
        }
      });
    } catch (DuplicateKeyException e) {
      throw new HelpManualConflictException(CONFLICT_MESSAGE, e);
    }
  }

  void fail(UUID manualId, String reason) {
    String safe = reason == null ? "Error de indexación" : reason;
    manualRepository.updateStatus(
        manualId, HelpManualStatus.FAILED,
        safe.length() > MAX_REASON_CHARS ? safe.substring(0, MAX_REASON_CHARS) : safe, null);
  }

  static List<HelpManualChunk> toChunks(UUID manualId, List<HelpParsedFeature> features) {
    List<HelpManualChunk> chunks = new ArrayList<>();
    for (HelpParsedFeature feature : features) {
      feature.blocks().forEach((type, text) -> chunks.add(new HelpManualChunk(
          UUID.randomUUID(), manualId, feature.pageNumber(), chunks.size(), text,
          new HelpSectionRef(feature.groupNumber(), feature.groupTitle(), feature.featureNumber(),
              feature.featureTitle(), type),
          null)));
    }
    return chunks;
  }
}
