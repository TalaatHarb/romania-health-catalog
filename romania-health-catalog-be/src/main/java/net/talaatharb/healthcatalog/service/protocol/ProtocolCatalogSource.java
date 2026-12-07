package net.talaatharb.healthcatalog.service.protocol;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.healthcatalog.model.CatalogItemType;
import net.talaatharb.healthcatalog.repository.CatalogItemRepository;
import net.talaatharb.healthcatalog.repository.DrugRepository;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProtocolCatalogSource {
	private static final int PAGE_SIZE = 500;
	private final CatalogItemRepository items;
	private final DrugRepository drugs;

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public ProtocolCatalog read(UUID versionId, LocalDate date) {
		var catalog = new ProtocolCatalog();
		readItems(catalog, versionId, CatalogItemType.COPAYMENT_LIST_ACTIVE_SUBSTANCE, date);
		readItems(catalog, versionId, CatalogItemType.COPAYMENT_LIST_DRUG, date);
		var page = PageRequest.of(0, PAGE_SIZE);
		long count = 0;
		while (true) {
			var slice = drugs.findProtocolSubstances(versionId, page);
			for (var drug : slice) {
				catalog.accept(true, false, drug.getActiveSubstance(), drug.getAtc(), "", "", "", "", "", date);
			}
			count += slice.getNumberOfElements();
			if (!slice.hasNext()) break;
			page = page.next();
		}
		log.info("Loaded {} distinct drug substance/ATC pairs for protocol resolution", count);
		catalog.validate();
		return catalog;
	}

	private void readItems(ProtocolCatalog catalog, UUID versionId, CatalogItemType type, LocalDate date) {
		var page = PageRequest.of(0, PAGE_SIZE);
		UUID after = null;
		long count = 0;
		boolean pack = type == CatalogItemType.COPAYMENT_LIST_DRUG;
		while (true) {
			var slice = after == null ? items.firstProtocolItems(versionId, type, page)
					: items.nextProtocolItems(versionId, type, after, page);
			for (var item : slice) {
				Map<String, Object> values = item.getDetails();
				catalog.accept(false, pack, value(values, pack ? "hgDci" : "activeSubstance"),
						value(values, pack ? "hgAtc" : "atc"), value(values, "copaymentListType"),
						value(values, pack ? "diseaseCode" : "diseasecategory"), value(values, "nhpCode"),
						value(values, "validFrom"), value(values, "validTo"), date);
			}
			count += slice.getNumberOfElements();
			if (count % 10_000 == 0) log.info("Read {} {} entries for protocol resolution", count, type);
			if (!slice.hasNext()) break;
			after = slice.getContent().getLast().getId();
		}
		log.info("Read {} {} entries for protocol resolution", count, type);
	}

	private static String value(Map<String, Object> values, String key) {
		Object value = values.get(key);
		return value == null ? "" : value.toString();
	}
}
