package com.example.multi_stores.repository;

import com.example.multi_stores.entity.ProductRequest;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductRequestRepository extends JpaRepository<ProductRequest, Long> {
}
