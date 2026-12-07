package net.talaatharb.healthcatalog.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(indexes = @Index(name = "idx_global_protocol_substance", columnList = "substance_key"),
		uniqueConstraints = @UniqueConstraint(columnNames = {"protocol_code", "substance_key"}))
@Getter
@Setter
public class GlobalProtocolMappingEntity extends GeneratedIdBaseEntity {
	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "protocol_code")
	private GlobalProtocolEntity protocol;
	@Column(name = "substance_key", nullable = false, length = 1000)
	private String substanceKey;
}
