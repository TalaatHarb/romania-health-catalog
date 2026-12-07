package net.talaatharb.healthcatalog.service.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

import net.talaatharb.healthcatalog.api.AbstractAPIIT;
import net.talaatharb.healthcatalog.model.CatalogItemEntity;
import net.talaatharb.healthcatalog.model.CatalogItemType;
import net.talaatharb.healthcatalog.model.DrugEntity;
import net.talaatharb.healthcatalog.model.HealthCatalogVersionEntity;
import net.talaatharb.healthcatalog.repository.CatalogItemRepository;
import net.talaatharb.healthcatalog.repository.DrugRepository;
import net.talaatharb.healthcatalog.repository.HealthCatalogVersionRepository;

@Transactional
class ProtocolCatalogSourceIT extends AbstractAPIIT {
	@Autowired private ProtocolCatalogSource source;
	@Autowired private CatalogItemRepository items;
	@Autowired private DrugRepository drugs;
	@Autowired private HealthCatalogVersionRepository versions;

	@Test
	void readsAllRelevantPagesWithoutExportingUnrelatedCatalogData() {
		var version = new HealthCatalogVersionEntity();
		version.setId(UUID.randomUUID());
		version.setIssueDate(Instant.now());
		version = versions.save(version);
		var records = new ArrayList<CatalogItemEntity>();
		for (int i = 0; i < 505; i++) {
			records.add(item(version, CatalogItemType.COPAYMENT_LIST_ACTIVE_SUBSTANCE,
					Map.of("activeSubstance", "SUBSTANCE" + i + "UM", "atc", "A10BA02")));
		}
		items.saveAllAndFlush(records);
		var first = items.firstProtocolItems(version.getId(), CatalogItemType.COPAYMENT_LIST_ACTIVE_SUBSTANCE, PageRequest.of(0, 500));
		assertTrue(first.hasNext());
		var last = items.nextProtocolItems(version.getId(), CatalogItemType.COPAYMENT_LIST_ACTIVE_SUBSTANCE,
				first.getContent().getLast().getId(), PageRequest.of(0, 500));
		assertFalse(last.hasNext());
		var target = items.findById(last.getContent().getLast().getId()).orElseThrow();
		target.setDetails(Map.of("activeSubstance", "VORICONAZOLUM", "atc", "J02AC03", "copaymentListType", "B"));
		items.save(target);
		items.save(item(version, CatalogItemType.COPAYMENT_LIST_DRUG,
				Map.of("hgDci", "VORICONAZOLUM", "hgAtc", "J02AC03", "copaymentListType", "B", "validTo", "2026-12-31")));
		items.save(item(version, CatalogItemType.COPAYMENT_LIST_DRUG,
				Map.of("hgDci", "EXPIREDUM", "hgAtc", "J02AC04", "validTo", "2025-12-31")));
		for (int i = 0; i < 2; i++) {
			var drug = new DrugEntity();
			drug.setId(UUID.randomUUID());
			drug.setVersion(version);
			drug.setActiveSubstance("FALLBACKUM");
			drug.setAtc("J02AC05");
			drugs.save(drug);
		}
		assertEquals(1, drugs.findProtocolSubstances(version.getId(), PageRequest.of(0, 500)).getNumberOfElements());

		var catalog = source.read(version.getId(), LocalDate.of(2026, 12, 1));
		assertEquals(1, catalog.matches("VORICONAZOLUM").size());
		assertTrue(catalog.reimbursed("VORICONAZOLUM", "J02AC03", "B"));
		assertTrue(catalog.entriesForAtc("J02AC04").isEmpty());
		assertTrue(catalog.entriesForAtc("J02AC05").iterator().next().historicalFallback());
	}

	private CatalogItemEntity item(HealthCatalogVersionEntity version, CatalogItemType type, Map<String, Object> details) {
		var item = new CatalogItemEntity();
		item.setVersion(version);
		item.setType(type);
		item.setDetails(details);
		return item;
	}
}
