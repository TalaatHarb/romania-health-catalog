package net.talaatharb.healthcatalog.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
public class GlobalProtocolEntity {
	@Id
	@Column(length = 64)
	private String code;
	@Column(columnDefinition = "text", nullable = false)
	private String documentJson;
}
