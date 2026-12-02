package com.mightyfin.WalletService.Reconciliation;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

@Repository 
public class LwdgerReconciliationRepo {


    private static final String SIGNED_AMOUNT = "CASE l.direction WHEN 'credit' THEN l.amount ELSE -l.amount END";

    private final JdbcTemplate jdbc;

    public LwdgerReconciliationRepo(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** wallets.balance must equal the sum of that wallet's signed ledger entries. */
    public List<Integer> walletsWhoseBalanceDiffersFromLedger(int limit) {
        return jdbc.queryForList("""
                SELECT w.id
                  FROM wallets w
                  LEFT JOIN wallet_ledger_entries l ON l.wallet_id = w.id
                 GROUP BY w.id, w.balance
                HAVING w.balance <> COALESCE(SUM(%s), 0)
                 ORDER BY w.id
                 LIMIT ?
                """.formatted(SIGNED_AMOUNT), Integer.class, limit);
    }

    /** wallets.held_balance must equal the sum of that wallet's PENDING cash-outs. */
    public List<Integer> walletsWhoseHoldDiffersFromPendingCashOuts(int limit) {
        return jdbc.queryForList("""
                SELECT w.id
                  FROM wallets w
                  LEFT JOIN wallet_transactions t
                         ON t.wallet_id = w.id
                        AND t.status = 'pending'
                        AND t.general_transaction_kind = 'cash_out'
                 GROUP BY w.id, w.held_balance
                HAVING w.held_balance <> COALESCE(SUM(t.amount), 0)
                 ORDER BY w.id
                 LIMIT ?
                """, Integer.class, limit);
    }

    /** A COMPLETE transaction must have exactly its one ledger row. */
    public List<Integer> completeTransactionsWithoutLedgerEntry(int limit) {
        return jdbc.queryForList("""
                SELECT t.id
                  FROM wallet_transactions t
                  LEFT JOIN wallet_ledger_entries l ON l.wallet_transaction_id = t.id
                 WHERE t.status = 'completed' AND l.id IS NULL
                 ORDER BY t.id
                 LIMIT ?
                """, Integer.class, limit);
    }

    /** Every ledger row's balance_after must equal the previous row's balance_after plus or minus its amount. */
    public List<Integer> ledgerEntriesBreakingTheBalanceChain(int limit) {
        return jdbc.queryForList("""
                SELECT id FROM (
                    SELECT l.id, l.balance_after,
                           COALESCE(LAG(l.balance_after) OVER (PARTITION BY l.wallet_id ORDER BY l.id), 0)
                             + %s AS expected
                      FROM wallet_ledger_entries l
                ) chain
                 WHERE balance_after <> expected
                 ORDER BY id
                 LIMIT ?
                """.formatted(SIGNED_AMOUNT), Integer.class, limit);
    }

    /** Borrower credit held for requests in review must equal the sum of its RESERVED reservations. */
    public List<Integer> walletsWhoseCreditReservedDiffers(int limit) {
        return jdbc.queryForList("""
                SELECT w.id FROM wallets w
                 WHERE w.credit_reserved <> COALESCE((SELECT SUM(r.amount) FROM wallet_credit_reservations r
                        WHERE r.borrower_wallet_id = w.id AND r.status = 'RESERVED'), 0)
                 ORDER BY w.id LIMIT ?
                """, Integer.class, limit);
    }

    /** Principal restored on a consumed reservation must equal the sum of its restoration rows (the same amount goes to every kind). */
    public List<Long> reservationsWhoseRestoredAmountDiffers(int limit) {
        return jdbc.queryForList("""
                SELECT r.id FROM wallet_credit_reservations r
                 WHERE r.status = 'CONSUMED'
                   AND r.restored_amount <> COALESCE((SELECT MAX(per_kind.total) FROM (
                            SELECT SUM(q.amount) AS total FROM wallet_disbursement_quota_restorations q
                             WHERE q.agreement_id = r.agreement_id GROUP BY q.quota_kind) per_kind), 0)
                 ORDER BY r.id LIMIT ?
                """, Long.class, limit);
    }

    /**
     * A wallet whose quota gate is on while its type no longer allows it. Such a wallet is already refused at reservation
     * time (fail closed); this surfaces it so someone decides: switch the gate off, or allow it on the type again.
     */
    public List<Integer> walletsWithQuotaGateTheirTypeForbids(int limit) {
        return jdbc.queryForList("""
                SELECT w.id FROM wallets w JOIN wallet_types t ON t.id = w.wallet_type_id
                 WHERE (w.can_supply_on_credit AND NOT t.may_enable_supply)
                    OR (w.can_originate_loans AND NOT t.may_enable_origination)
                 ORDER BY w.id LIMIT ?
                """, Integer.class, limit);
    }
}
