package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderStreamListener;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;

/** Asks the model adapter to stream the answer instead of waiting for it.
 * @param listener receives text deltas, complete tool calls and the usage as they arrive
 * @param control cancels the HTTP call in flight
 * @param attemptStarted runs when a provider attempt begins; it throws when an earlier attempt already sent
 *     bytes to the client, so a fallback never repeats text */
@SuppressWarnings("PMD.CommentSize")
public record AssistantStreaming(ProviderStreamListener listener, StreamControl control, Runnable attemptStarted) { }
