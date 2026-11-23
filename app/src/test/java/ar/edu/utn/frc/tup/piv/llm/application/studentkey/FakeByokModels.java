package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Modelos habilitados por el ADMIN en memoria, para probar el catálogo y la cadena sin base. */
public final class FakeByokModels implements ByokModelPort {
  /** Motivo de las operaciones que estas pruebas no usan. */
  private static final String NOT_USED = "No se usa en estas pruebas";
  /** Modelos de la organización. */
  private final List<ByokModel> models = new ArrayList<>();

  /** @return OpenAI oficial y Gemini, marcados para las dos funciones */
  public static FakeByokModels openAiAndGemini() {
    return new FakeByokModels()
        .with("openai", "openai-compatible", "https://api.openai.com/v1", RetentionClass.FORCED_NO_STORE)
        .with("gemini", "gemini", null, RetentionClass.UNKNOWN);
  }

  /** Agrega un modelo marcado para el tutor y para Ask y Agent.
   * @param provider identificador del proveedor
   * @param providerKey adaptador
   * @param baseUrl URL base del despliegue, o {@code null}
   * @param retention retención declarada
   * @return este objeto */
  public FakeByokModels with(String provider, String providerKey, String baseUrl, RetentionClass retention) {
    return with(provider, providerKey, baseUrl, new Policy(retention, false, null, null, PROBE_MODELS));
  }

  /** Agrega un modelo marcado para el tutor y para Ask y Agent.
   * @param provider identificador del proveedor
   * @param providerKey adaptador
   * @param baseUrl URL base del despliegue, o {@code null}
   * @param policy retención, aceptación y prueba
   * @return este objeto */
  public FakeByokModels with(String provider, String providerKey, String baseUrl, Policy policy) {
    models.add(new ByokModel(UUID.randomUUID(), provider, provider + "-model", provider + "-model", false, true,
        new Origin(providerKey, baseUrl, ByokProviderId.label(providerKey, baseUrl)), policy));
    return this;
  }

  /** {@inheritDoc} */
  @Override
  public List<ByokModel> list(UUID organizationId) {
    return List.copyOf(models);
  }

  /** {@inheritDoc} */
  @Override
  public void replace(UUID organizationId, List<Mark> marks, UUID actor, Instant at) {
    throw new UnsupportedOperationException("No se usa en estas pruebas");
  }

  /** {@inheritDoc} */
  @Override
  public Set<UUID> existing(UUID organizationId, Set<UUID> deploymentIds) {
    return Set.of();
  }

  /** {@inheritDoc} */
  @Override
  public ByokModel addCatalogModel(UUID organizationId, String modelId) {
    throw new UnsupportedOperationException(NOT_USED);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<ByokModel> catalogModel(UUID organizationId, UUID deploymentId) {
    return Optional.empty();
  }

  /** {@inheritDoc} */
  @Override
  public boolean isProviderCatalogModel(UUID organizationId, UUID deploymentId) {
    return true;
  }
  /** {@inheritDoc} */
  @Override
  public boolean catalogModelExists(UUID organizationId, String modelId) {
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean removeCatalogModel(UUID organizationId, UUID deploymentId) {
    throw new UnsupportedOperationException(NOT_USED);
  }

  /** {@inheritDoc} */
  @Override
  public ByokModel addProviderModel(UUID organizationId, UUID byokProviderId, UUID courseOrNull, String modelId) {
    throw new UnsupportedOperationException(NOT_USED);
  }

  /** {@inheritDoc} */
  @Override
  public List<ByokModel> listCourse(UUID organizationId, UUID courseId) {
    return List.of();
  }

  /** {@inheritDoc} */
  @Override
  public void markCatalogModel(UUID organizationId, UUID deploymentId, RetentionClass retention, boolean accepted,
      UUID actor, Instant at) {
    throw new UnsupportedOperationException(NOT_USED);
  }

  /** {@inheritDoc} */
  @Override
  public boolean providerModelExists(UUID organizationId, String provider, UUID courseOrNull, String modelId) {
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public List<UUID> courseCopies(UUID organizationId, String provider, String modelId) {
    return List.of();
  }

  /** {@inheritDoc} */
  @Override
  public void promoteCourseCopies(UUID organizationId, List<UUID> copies, UUID target) {
    throw new UnsupportedOperationException(NOT_USED);
  }

  /** {@inheritDoc} */
  @Override
  public int countCatalogModels(UUID organizationId, UUID courseOrNull) {
    return 0;
  }

  /** {@inheritDoc} */
  @Override
  public int removeProviderModels(UUID organizationId, UUID byokProviderId) {
    throw new UnsupportedOperationException(NOT_USED);
  }
}
