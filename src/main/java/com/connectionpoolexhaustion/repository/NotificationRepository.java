package com.connectionpoolexhaustion.repository;

import com.connectionpoolexhaustion.domain.Notification;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationRepository extends JpaRepository<Notification, Long> {
}
