package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Límite de estrategia para un módulo proveedor: la app depende solo de este
 * SPI; cada adapter posee su SDK, autenticación y mapeo de request/response. */
@SuppressWarnings("PMD.CommentSize")
public interface AiProviderAdapter {
  /** @return metadatos estáticos del proveedor (clave, nombre, versión, capacidades) */
  ProviderDescriptor descriptor();

  /** Declaración del motor efectivo, nunca deducida de una URL o tarifa ausente.
   * @param modelId modelo realmente cargado
   * @return true solo para cómputo en proceso sin factura externa */
  default boolean isNonBillableLocalModel(String modelId) {
    return false;
  }

  /** @param credential material de credencial a validar
   * @throws ProviderException si el proveedor rechaza la credencial */
  void validate(ProviderCredentialMaterial credential);

  /** @param credential credencial usada para consultar el catálogo de modelos
   * @return modelos disponibles para esa credencial */
  List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential);

  /** @param credential credencial a usar
   * @param invocation parámetros de la invocación (modelo, mensajes, etc.)
   * @return respuesta completa del proveedor */
  ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation);

  /** Por defecto ignora el formato y delega en la invocación sin esquema; solo
   * los adapters que lo soportan lo sobrescriben.
   * @param credential credencial a usar
   * @param invocation parámetros de la invocación
   * @param format esquema que debe respetar la salida, o {@code null}
   * @return respuesta completa del proveedor */
  default ProviderReply invoke(
      ProviderCredentialMaterial credential, ProviderInvocation invocation, ResponseFormat format) {
    return invoke(credential, invocation);
  }

  /** Por defecto delega en {@link #invoke} y entrega el texto completo como un
   * único delta, para proveedores sin streaming real.
   * @param credential credencial a usar
   * @param invocation parámetros de la invocación
   * @param onDelta callback invocado con cada fragmento de texto
   * @return respuesta completa del proveedor */
  default ProviderReply stream(
      ProviderCredentialMaterial credential,
      ProviderInvocation invocation,
      Consumer<String> onDelta) {
    return stream(credential, invocation, ProviderStreamListener.textOnly(onDelta), new StreamControl());
  }

  /** Streams the answer. By default it calls {@link #invoke} and replays the complete reply as one text
   * delta, its tool calls and its usage, for providers without real streaming.
   * @param credential credencial a usar
   * @param invocation parámetros de la invocación
   * @param listener receives text deltas, complete tool calls and the usage
   * @param control lets the caller cancel and lets the adapter abort its HTTP call
   * @return the complete reply
   * @throws StreamCancelledException if the caller cancelled
   * @throws InvocationDeadlineExceededException if the deadline passed */
  default ProviderReply stream(
      ProviderCredentialMaterial credential,
      ProviderInvocation invocation,
      ProviderStreamListener listener,
      StreamControl control) {
    control.throwIfStopped();
    ProviderReply reply = invoke(credential, invocation);
    control.throwIfStopped();
    if (!reply.text().isEmpty() || reply.toolCalls().isEmpty()) {
      listener.onTextDelta(reply.text());
    }
    reply.toolCalls().forEach(listener::onToolCall);
    listener.onUsage(reply.reportedUsage());
    return reply;
  }

  /** Por defecto el proveedor no genera embeddings; solo los adapters
   * que los soportan sobrescriben este metodo.
   * @param credential credencial a usar
   * @param request modelo, textos y rol de los textos
   * @return un vector por texto, en el mismo orden
   * @throws ProviderException si no genera embeddings */
  default ProviderEmbeddings embed(
      ProviderCredentialMaterial credential, ProviderEmbeddingRequest request) {
    throw new ProviderException(
        "UNSUPPORTED_OPERATION", "El proveedor " + descriptor().key() + " no genera embeddings");
  }

  /** Por defecto todos los modelos tienen las capacidades del proveedor; los
   * adapters cuyos modelos difieren (p. ej. de razonamiento) lo sobrescriben.
   * @param modelId modelo a invocar
   * @return parámetros de inferencia que ese modelo realmente admite */
  default ProviderCapabilities capabilitiesFor(String modelId) {
    return descriptor().capabilities();
  }

  /** Por defecto se puede registrar cualquier modelo; los adapters que limitan
   * el descubrimiento a una lista fija rechazan los de chat que no están en ella.
   * @param configuration configuración de la credencial, sin secretos
   * @param modelId modelo de chat a registrar
   * @return {@code true} si el modelo se puede registrar con esa credencial */
  default boolean isRegistrable(Map<String, String> configuration, String modelId) {
    return true;
  }

  /** Por defecto una credencial puede registrar modelos de embeddings; los
   * adapters con hosts reservados a otro uso los rechazan.
   * @param configuration configuración de la credencial, sin secretos
   * @return {@code true} si la credencial puede registrar embeddings */
  default boolean registersEmbeddings(Map<String, String> configuration) {
    return true;
  }

  /** Por defecto un proveedor sirve texto; el que solo vectoriza (p. ej. un
   * motor en proceso) lo declara para que sus modelos se registren como
   * embeddings aunque el nombre no lo diga (multilingual-e5-base).
   * @return {@code true} si todos sus modelos son de embeddings */
  default boolean embeddingOnly() {
    return false;
  }
}
