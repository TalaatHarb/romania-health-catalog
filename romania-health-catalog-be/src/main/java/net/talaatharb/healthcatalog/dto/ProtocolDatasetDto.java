package net.talaatharb.healthcatalog.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record ProtocolDatasetDto(boolean installed, Instant updatedAt, UUID catalogVersionId,
		LocalDate catalogDate, String indexUrl, List<String> detailUrls,
		int protocolCount, int mappingCount, int issueCount) {
	public static ProtocolDatasetDto empty() {
		return new ProtocolDatasetDto(false, null, null, null, null, List.of(), 0, 0, 0);
	}
}
