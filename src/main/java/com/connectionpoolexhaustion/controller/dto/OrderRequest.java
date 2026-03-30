package com.connectionpoolexhaustion.controller.dto;

import java.math.BigDecimal;

public record OrderRequest(Long userId, BigDecimal totalAmount) {
}
