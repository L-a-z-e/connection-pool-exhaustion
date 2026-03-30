package com.connectionpoolexhaustion.repository;

import com.connectionpoolexhaustion.domain.Order;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OrderRepository extends JpaRepository<Order, Long> {

    List<Order> findByUserIdAndStatus(Long userId, Order.OrderStatus status);
}
