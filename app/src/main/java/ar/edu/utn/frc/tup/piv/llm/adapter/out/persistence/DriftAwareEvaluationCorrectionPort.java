package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrectionRecorded;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationCorrectionPort;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/** Enganche de la deriva (V3) sin tocar el servicio de correcciones:
 * decora la persistencia y, al guardar una corrección, publica
 * {@link EvaluationCorrectionRecorded}. Toda corrección docente pasa por
 * acá. Delega en {@link EvaluationCorrectionRepository}. */
@Primary
@Component
public class DriftAwareEvaluationCorrectionPort implements EvaluationCorrectionPort {
  /** Persistencia real de las correcciones. */
  private final EvaluationCorrectionRepository delegate;
  /** Publicador de eventos de aplicación. */
  private final ApplicationEventPublisher publisher;

  /** @param delegateParam persistencia real de las correcciones
   * @param publisherParam publicador de eventos de aplicación */
  public DriftAwareEvaluationCorrectionPort(
      EvaluationCorrectionRepository delegateParam, ApplicationEventPublisher publisherParam) {
    this.delegate = delegateParam;
    this.publisher = publisherParam;
  }

  /** {@inheritDoc} */
  @Override
  public void lock(UUID evaluationId) {
    delegate.lock(evaluationId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<EvaluationCorrection> insert(EvaluationCorrection correction) {
    Optional<EvaluationCorrection> saved = delegate.insert(correction);
    saved.ifPresent(found -> publisher.publishEvent(new EvaluationCorrectionRecorded(found)));
    return saved;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<EvaluationCorrection> findLatest(UUID evaluationId) {
    return delegate.findLatest(evaluationId);
  }

  /** {@inheritDoc} */
  @Override
  public List<EvaluationCorrection> findAll(UUID evaluationId) {
    return delegate.findAll(evaluationId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Integer> findCurrentScore(UUID evaluationId) {
    return delegate.findCurrentScore(evaluationId);
  }
}
