package net.talaatharb.healthcatalog.dto;

import java.util.UUID;

import net.talaatharb.healthcatalog.model.CatalogImportEntity.Status;

public record ProtocolImportDto(UUID id, Status status, String phase, String error,
		int protocolCount, int mappingCount, int candidateCount, int issueCount) { }
