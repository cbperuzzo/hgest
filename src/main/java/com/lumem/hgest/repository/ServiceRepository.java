package com.lumem.hgest.repository;

import com.lumem.hgest.model.service.Service;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface ServiceRepository extends JpaRepository<Service,Long>, JpaSpecificationExecutor<Service> {
}
