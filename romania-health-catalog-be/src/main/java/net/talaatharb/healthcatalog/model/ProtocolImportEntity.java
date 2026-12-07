package net.talaatharb.healthcatalog.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import lombok.Getter;
import lombok.Setter;
import net.talaatharb.healthcatalog.model.CatalogImportEntity.Status;

@Entity
@Getter
@Setter
public class ProtocolImportEntity extends BaseEntity {
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Status status;
	private String phase;
	@Column(length = 1000)
	private String error;
	private int protocolCount;
	private int mappingCount;
	private int candidateCount;
	private int issueCount;
	@Column(columnDefinition = "text")
	private String resultJson;
}
