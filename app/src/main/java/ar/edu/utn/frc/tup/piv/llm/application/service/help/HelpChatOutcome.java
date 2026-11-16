package ar.edu.utn.frc.tup.piv.llm.application.service.help;

// Respuesta, funcionalidad a recordar (null conserva la anterior),
// opciones ofrecidas, resto pendiente de una respuesta larga y si sale
// entera, sin cortarse (los índices y el Paso a paso).
record HelpChatOutcome(
    String reply, String featureNumber, String options, String continuation, boolean whole, HelpChatGuide guide) {

  HelpChatOutcome(String replyParam, String featureParam) {
    this(replyParam, featureParam, null, null, false, null);
  }

  HelpChatOutcome(String replyParam, String featureParam, String optionsParam, String continuationParam) {
    this(replyParam, featureParam, optionsParam, continuationParam, false, null);
  }

  HelpChatOutcome(String replyParam, String featureParam, String optionsParam, String continuationParam,
      boolean wholeParam) {
    this(replyParam, featureParam, optionsParam, continuationParam, wholeParam, null);
  }
}
