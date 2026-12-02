package com.mightyfin.WalletService.Repo;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mightyfin.WalletService.entity.WalletQuotaRestoration;

public interface WalletQuotsRestorationRepo extends JpaRepository<WalletQuotaRestoration,Long>{

        Optional<WalletQuotaRestoration> findByReservationIdAndRepaymentReference(Long reservationId, String repaymentReference);

}
