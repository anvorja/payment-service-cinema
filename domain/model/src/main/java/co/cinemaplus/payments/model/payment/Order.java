package co.cinemaplus.payments.model.payment;

/** La compra que se paga. El contexto se devuelve tal cual al anunciar el resultado. */
public record Order(int id, String context) { }
