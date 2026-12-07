package net.talaatharb.healthcatalog.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import net.talaatharb.healthcatalog.model.ProtocolDatasetEntity;

public interface ProtocolDatasetRepository extends JpaRepository<ProtocolDatasetEntity, Integer> { }
