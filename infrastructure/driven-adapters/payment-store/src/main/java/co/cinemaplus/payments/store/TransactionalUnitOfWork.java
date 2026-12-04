package co.cinemaplus.payments.store;

import co.cinemaplus.payments.model.payment.gateways.UnitOfWork;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class TransactionalUnitOfWork implements UnitOfWork {
    private final TransactionTemplate transaction;

    public TransactionalUnitOfWork(TransactionTemplate transaction) {
        this.transaction = transaction;
    }

    @Override
    public <T> T execute(Supplier<T> action) {
        return transaction.execute(status -> action.get());
    }
}
