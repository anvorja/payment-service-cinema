package co.cinemaplus.payments.api;

import static org.assertj.core.api.Assertions.assertThat;

import co.cinemaplus.payments.model.exceptions.DomainException;
import co.cinemaplus.payments.model.exceptions.GatewayUnavailableException;
import co.cinemaplus.payments.model.exceptions.InvalidNotificationException;
import co.cinemaplus.payments.model.exceptions.InvalidRechargeException;
import co.cinemaplus.payments.model.exceptions.PaymentNotFoundException;
import java.util.List;
import org.junit.jupiter.api.Test;

class ErrorHandlerTest {
    private final ErrorHandler handler = new ErrorHandler();

    @Test
    void whenTheDomainFails_shouldAnswerWithItsStatusAndCode() {
        final List<DomainException> errors = List.of(new PaymentNotFoundException(), new InvalidNotificationException(),
                new InvalidRechargeException(1, 2), new GatewayUnavailableException());

        assertThat(errors.stream().map(handler::onDomainError).map(r -> r.getStatusCode().value()))
                .containsExactly(404, 401, 422, 503);
        assertThat(handler.onDomainError(errors.getFirst()).getBody().code()).isEqualTo(PaymentNotFoundException.CODE);
    }

    @Test
    void whenSomethingUnexpectedFails_shouldHideTheDetails() {
        final var response = handler.onUnexpectedError(new IllegalStateException("SELECT secreto"));

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody().detail()).doesNotContain("secreto");
    }
}
