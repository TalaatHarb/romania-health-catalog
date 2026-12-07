package net.talaatharb.healthcatalog.service.protocol;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.healthcatalog.dto.ProtocolDatasetDto;
import net.talaatharb.healthcatalog.dto.ProtocolExtractionDto;
import net.talaatharb.healthcatalog.dto.ProtocolImportRequestDto;
import net.talaatharb.healthcatalog.model.CatalogImportEntity.Status;
import net.talaatharb.healthcatalog.model.GlobalProtocolEntity;
import net.talaatharb.healthcatalog.model.GlobalProtocolMappingEntity;
import net.talaatharb.healthcatalog.model.ProtocolDatasetEntity;
import net.talaatharb.healthcatalog.repository.GlobalProtocolMappingRepository;
import net.talaatharb.healthcatalog.repository.GlobalProtocolRepository;
import net.talaatharb.healthcatalog.repository.ProtocolDatasetRepository;
import net.talaatharb.healthcatalog.repository.ProtocolImportRepository;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProtocolDataService {
	private final GlobalProtocolRepository protocols;
	private final GlobalProtocolMappingRepository mappings;
	private final ProtocolDatasetRepository datasets;
	private final ProtocolImportRepository jobs;
	private final ObjectMapper mapper;
	private final EntityManager entityManager;

	@Transactional
	public void replace(ProtocolExtractionDto result, ProtocolImportRequestDto request, UUID jobId) {
		if (result.protocols().isEmpty() || result.protocols().stream().allMatch(p -> p.mappings().isEmpty())) {
			throw new IllegalArgumentException("Cannot replace protocols with an empty confirmed dataset");
		}
		var entities = new ArrayList<GlobalProtocolEntity>();
		var associations = new ArrayList<GlobalProtocolMappingEntity>();
		for (var protocol : result.protocols()) {
			var entity = new GlobalProtocolEntity();
			entity.setCode(protocol.code());
			entity.setDocumentJson(json(protocol));
			entities.add(entity);
			for (String key : protocol.mappings().stream().map(m -> ProtocolNames.key(m.activeSubstance())).distinct().toList()) {
				if (key.isEmpty() || key.length() > 1000) throw new IllegalArgumentException("Invalid confirmed substance identity");
				var association = new GlobalProtocolMappingEntity();
				association.setProtocol(entity);
				association.setSubstanceKey(key);
				associations.add(association);
			}
		}
		var job = jobs.findById(jobId).orElseThrow(() -> new IllegalStateException("Protocol import job not found"));
		job.setResultJson(json(result));
		job.setProtocolCount(result.protocols().size());
		job.setMappingCount(result.protocols().stream().mapToInt(p -> p.mappings().size()).sum());
		job.setCandidateCount(result.protocols().stream().mapToInt(p -> p.candidates().size()).sum());
		job.setIssueCount(result.issues().size());
		job.setStatus(Status.SUCCEEDED);
		job.setPhase("COMPLETE");
		var metadata = new ProtocolDatasetDto(true, Instant.now(), request.catalogVersionId(), result.catalogDate(),
				request.indexUrl(), request.detailUrls(), job.getProtocolCount(), job.getMappingCount(), job.getIssueCount());
		var dataset = new ProtocolDatasetEntity();
		dataset.setId(1);
		dataset.setMetadataJson(json(metadata));
		// Job success and the replacement commit together; a failed save leaves the old dataset intact.
		mappings.deleteAllInBatch();
		protocols.deleteAllInBatch();
		entityManager.clear();
		var saved = new LinkedHashMap<String, GlobalProtocolEntity>();
		for (var entity : protocols.saveAll(entities)) saved.put(entity.getCode(), entity);
		for (var association : associations) association.setProtocol(saved.get(association.getProtocol().getCode()));
		mappings.saveAll(associations);
		datasets.save(dataset);
		jobs.save(job);
	}

	@Transactional(readOnly = true)
	public ProtocolDatasetDto metadata() {
		return datasets.findById(1).map(d -> read(d.getMetadataJson(), ProtocolDatasetDto.class))
				.orElseGet(ProtocolDatasetDto::empty);
	}

	@Transactional(readOnly = true)
	public Optional<List<Map<String, Object>>> forDrug(String substance, List<Map<String, Object>> drugPackages) {
		if (!datasets.existsById(1)) return Optional.empty();
		substance = resolveSubstance(substance, drugPackages);
		if (substance == null || substance.isBlank()) return Optional.of(List.of());
		String key = ProtocolNames.key(substance);
		var result = new ArrayList<Map<String, Object>>();
		for (var entity : protocols.findForSubstance(key)) {
			var protocol = read(entity.getDocumentJson(), ProtocolExtractionDto.Protocol.class);
			var data = new LinkedHashMap<String, Object>();
			data.put("codeProtocolTherap", protocol.code());
			data.put("descProtocolTherap", protocol.description());
			data.put("copaymentListType", protocol.list());
			data.put("mfPrescription", protocol.mfPrescription());
			data.put("indexSource", protocol.indexSource());
			data.put("detailSources", protocol.detailSources());
			data.put("mappings", protocol.mappings().stream()
					.filter(m -> ProtocolNames.key(m.activeSubstance()).equals(key)).toList());
			result.add(data);
		}
		return Optional.of(result);
	}

	private String resolveSubstance(String supplied, List<Map<String, Object>> packages) {
		var names = new LinkedHashMap<String, String>();
		for (var entry : packages) {
			if (entry.get("hgDci") instanceof String name && !name.isBlank()) {
				String key = ProtocolNames.key(name);
				if (!key.isEmpty()) names.putIfAbsent(key, name);
			}
		}
		if (names.size() == 1) return names.values().iterator().next();
		if (names.size() > 1) {
			log.warn("Ambiguous drug-specific reimbursement DCI; using the catalog drug substance instead");
		}
		return supplied;
	}

	private String json(Object value) {
		try {
			return mapper.writer().without(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).writeValueAsString(value);
		} catch (JsonProcessingException ex) {
			throw new IllegalStateException("Unable to serialize protocol data", ex);
		}
	}

	private <T> T read(String json, Class<T> type) {
		try {
			return mapper.readValue(json, type);
		} catch (JsonProcessingException ex) {
			throw new IllegalStateException("Stored protocol data is invalid", ex);
		}
	}
}
