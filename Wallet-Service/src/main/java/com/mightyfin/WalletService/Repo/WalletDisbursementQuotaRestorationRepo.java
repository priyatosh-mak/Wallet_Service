package com.mightyfin.WalletService.Repo;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mightyfin.WalletService.entity.WalletDisbursementQuotaRestoration;

public interface WalletDisbursementQuotaRestorationRepo extends JpaRepository<WalletDisbursementQuotaRestoration,Long>{

        List<WalletDisbursementQuotaRestoration> findByAgreementIdAndRepaymentReference(Integer agreementId, String repaymentReference);

}
