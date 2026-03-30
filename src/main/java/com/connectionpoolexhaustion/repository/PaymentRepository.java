package com.connectionpoolexhaustion.repository;

import com.connectionpoolexhaustion.domain.Payment;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentRepository extends JpaRepository<Payment, Long> {
}
