package co.cinemaplus.payments.scheduler;

import co.cinemaplus.payments.usecase.reconcilepayments.ReconcilePaymentsUseCase;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
public class ReconciliationJob {
    private static final Logger log = LoggerFactory.getLogger(ReconciliationJob.class);

    private final ReconcilePaymentsUseCase reconcilePayments;

    public ReconciliationJob(ReconcilePaymentsUseCase reconcilePayments) {
        this.reconcilePayments = reconcilePayments;
    }

    @Scheduled(fixedDelayString = "${payments.reconcile-interval-seconds}", timeUnit = TimeUnit.SECONDS)
    public void run() {
        try {
            reconcilePayments.reconcile();
        } catch (RuntimeException e) {
            log.warn("Reconciliación de pagos interrumpida, se reintenta: {}", e.toString());
        }
    }
}
