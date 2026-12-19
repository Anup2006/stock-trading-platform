package com.trading.portfolioservice.repository;

import com.trading.portfolioservice.entity.Holding;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface HoldingRepo extends JpaRepository<Holding,String> {

    List<Holding> findByUserId(String userId);
    Optional<Holding> findByUserIdAndSymbol(String userId, String symbol);
}
