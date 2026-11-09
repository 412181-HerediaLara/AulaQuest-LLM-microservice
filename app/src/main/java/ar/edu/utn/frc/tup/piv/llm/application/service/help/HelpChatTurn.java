package ar.edu.utn.frc.tup.piv.llm.application.service.help;

/**
 * Un turno del chat.
 * @param userText mensaje de la persona
 * @param reply respuesta
 * @param featureNumber funcionalidad a recordar
 * @param options opciones ofrecidas
 * @param continuation resto pendiente
 */
record HelpChatTurn(String userText, String reply, String featureNumber, String options, String continuation) {
}
