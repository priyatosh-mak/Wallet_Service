package com.mightyfin.WalletService.Service;

import java.math.BigDecimal;

import com.mightyfin.WalletService.Dto.response.CreditReservationResponse;

public interface CreditReservationService {

    CreditReservationResponse reserve(ReserveCreditCommand command);

    /** Reserved to consumed. Repeating it returns the stored result. */
    CreditReservationResponse consume(Integer agreementId);

    /** Reserved to released. Refused once consumed (clawback waits for Loan's cancel rules). Repeating is a no-op. */
    CreditReservationResponse release(Integer agreementId, String reason);

    /** Gives back one overdue reservation. Returns false when it was not due (decided meanwhile). Own transaction. */
    boolean expire(Long reservationId);

    /**
     * Principal of a consumed loan was repaid: puts at most that much back into the supplier's and the originator's
     * quota. The total restored for an agreement never exceeds what was taken. {@code repaymentReference} is Loan's id
     * of the repayment; the same reference twice restores once.
     */
    CreditReservationResponse restore(Integer agreementId, String repaymentReference, BigDecimal principalRepaid);

    /**
     * A disbursed loan was cancelled and the principal that was never used or was returned goes back: same effect and the same
     * limits as {@link #restore}, recorded with reason {@code cancelled}. {@code reference} is Loan's id of the cancellation.
     */
    CreditReservationResponse restoreCancelled(Integer agreementId, String reference, BigDecimal leftoverPrincipal);
}
