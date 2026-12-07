package net.talaatharb.healthcatalog.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
public class ProtocolDatasetEntity {
	@Id
	private Integer id;
	@Column(columnDefinition = "text", nullable = false)
	private String metadataJson;
}
