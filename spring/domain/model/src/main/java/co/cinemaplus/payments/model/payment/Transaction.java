package co.cinemaplus.payments.model.payment;

/** lastFour: últimos dígitos si se pagó con tarjeta; nunca el número. */
public record Transaction(String id, String methodType, String lastFour) {
    private static final String CARD = "CARD";

    public boolean isCard() {
        return CARD.equals(methodType);
    }
}
