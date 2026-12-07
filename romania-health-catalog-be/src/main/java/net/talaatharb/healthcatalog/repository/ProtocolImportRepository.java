package net.talaatharb.healthcatalog.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import net.talaatharb.healthcatalog.model.CatalogImportEntity.Status;
import net.talaatharb.healthcatalog.model.ProtocolImportEntity;

public interface ProtocolImportRepository extends JpaRepository<ProtocolImportEntity, UUID> {
	List<ProtocolImportEntity> findByStatus(Status status);
}
