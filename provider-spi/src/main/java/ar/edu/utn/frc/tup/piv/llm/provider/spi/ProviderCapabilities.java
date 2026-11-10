package ar.edu.utn.frc.tup.piv.llm.provider.spi;

// What a provider or model supports. `//` and not Javadoc: Checkstyle asks
// for one @param per component and PMD CommentSize caps Javadoc at 6 lines.
// Components: lists its models, streams tokens for real, honors a JSON
// schema, accepts a seed, a temperature, top-p and top-k, reports a backend
// fingerprint, and accepts tool definitions and returns tool calls.
public record ProviderCapabilities(
    boolean modelDiscovery,
    boolean streaming,
    boolean structuredJson,
    boolean seed,
    boolean temperature,
    boolean topP,
    boolean topK,
    boolean providerFingerprint,
    boolean tools) { }
