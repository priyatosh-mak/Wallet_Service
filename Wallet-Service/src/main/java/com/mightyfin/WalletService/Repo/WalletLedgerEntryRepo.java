package com.mightyfin.WalletService.Repo;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mightyfin.WalletService.entity.WalletLedgerEntry;

public interface WalletLedgerEntryRepo extends JpaRepository<WalletLedgerEntry,Long>{

}
