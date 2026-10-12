package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.CorpusRequests;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProviderResponsePort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProvidersPort;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/** MOD-H10b: proveedores falsos con su propio modelo (no comparten caché con nadie) y un "oráculo" que
 * responde según la etiqueta del corpus. Sin llamadas reales. */
final class FakeProviders {

  private FakeProviders() { }

  /** Un proveedor que no se llama: solo dice con qué responde. */
  static ModerationClassifierPort named(String provider) {
    ProviderConfig config = new ProviderConfig(provider, "fake-" + UUID.randomUUID(), "fp");
    return new ModerationClassifierPort() {
      @Override
      public ClassificationResult classify(ClassificationRequest request) {
        throw new IllegalStateException("las pruebas no llaman a proveedores reales");
      }

      @Override
      public String providerId() {
        return provider;
      }

      @Override
      public Optional<ProviderConfig> config() {
        return Optional.of(config);
      }
    };
  }

  /** @param cacheable los proveedores habilitados, en el orden del ruteo
   * @param deciding los ids que deciden */
  static ModerationProvidersPort port(List<ModerationClassifierPort> cacheable, List<String> deciding) {
    return new ModerationProvidersPort() {
      @Override
      public List<ModerationClassifierPort> cacheable() {
        return cacheable;
      }

      @Override
      public List<String> deciding() {
        return deciding;
      }
    };
  }

  /** Guarda la respuesta del oráculo a cada caso: marca (score 0,95) los que deben bloquearse y deja
   * limpios los demás; con {@code wrong} acierta al revés en esos casos. */
  static void store(
      ModerationProviderResponsePort responses,
      ModerationClassifierPort provider,
      List<CorpusCase> cases,
      Predicate<CorpusCase> wrong) {
    ProviderConfig config = provider.config().orElseThrow();
    for (CorpusCase one : cases) {
      boolean flag = one.label().block() != wrong.test(one);
      responses.save(CorpusRequests.hashOf(one), config, flag
          ? new ClassificationResult(0.95, true, "OFFENSIVE", provider.providerId())
          : ClassificationResult.allow(provider.providerId()));
    }
  }
}
