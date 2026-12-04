package co.cinemaplus.payments;

/** Error que ve quien llama, como {"detail": "..."}. */
class ApiException extends RuntimeException {
    final int status;

    ApiException(int status, String detail) {
        super(detail);
        this.status = status;
    }
}
