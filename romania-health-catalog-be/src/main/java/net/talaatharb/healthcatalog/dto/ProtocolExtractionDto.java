package net.talaatharb.healthcatalog.dto;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Global protocol mappings; reimbursement availability is not protocol coverage.
 */
public record ProtocolExtractionDto(LocalDate catalogDate, List<Protocol> protocols, List<Issue> issues) {

	public record Source(URI url, int page) { }

	public enum EvidenceKind {
		INDEX_DCI, INDEX_ATC, PROTOCOL_DCI, TREATMENT_HEADING, TREATMENT_INDICATION,
		TREATMENT_TABLE, CATALOG_FALLBACK, AMBIGUOUS_NAME, ATC_LIKE_PROTOCOL_CODE
	}

	public record Evidence(EvidenceKind kind, Source source, String text) { }

	public record Mapping(String activeSubstance, String atc, boolean currentlyReimbursed,
			List<Evidence> evidence) { }

	public record Protocol(String code, String description, String list, String mfPrescription,
			Source indexSource, List<Source> detailSources, List<Mapping> mappings, List<Mapping> candidates) {
		@JsonProperty(value = "atcCode", access = JsonProperty.Access.READ_ONLY)
		public String atcCode() {
			return String.join(" ", mappings.stream().map(Mapping::atc).distinct().sorted().toList());
		}
	}

	public record Issue(String protocolCode, String message) { }
}
