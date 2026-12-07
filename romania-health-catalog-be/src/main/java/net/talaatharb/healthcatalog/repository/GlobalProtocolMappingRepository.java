package net.talaatharb.healthcatalog.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import net.talaatharb.healthcatalog.model.GlobalProtocolMappingEntity;

public interface GlobalProtocolMappingRepository extends JpaRepository<GlobalProtocolMappingEntity, UUID> { }
