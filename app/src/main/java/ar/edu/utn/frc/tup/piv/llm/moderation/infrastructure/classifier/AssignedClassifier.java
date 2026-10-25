package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Target;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import java.util.Optional;

/** Classified response retains the actual non-secret dispatch identity.
 * @param delegate configured classifier
 * @param target actual physical destination */
public record AssignedClassifier(MeteredClassifier delegate, Target target) implements MeteredClassifier {
  @Override
  public Metered classifyMetered(ClassificationRequest request) {
    return ClassifierHttp.withTarget(target, () -> delegate.classifyMetered(request));
  }

  @Override
  public String providerId() {
    return delegate.providerId();
  }

  @Override
  public Optional<ProviderConfig> config() {
    return delegate.config();
  }
}
