package net.talaatharb.healthcatalog.service.protocol;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import net.talaatharb.healthcatalog.model.CatalogItemType;
import net.talaatharb.healthcatalog.repository.CatalogItemRepository;
import net.talaatharb.healthcatalog.repository.DrugRepository;

@Service
@RequiredArgsConstructor
public class ProtocolCatalogSource {
	private final CatalogItemRepository items;
	private final DrugRepository drugs;
	private final EntityManager entityManager;

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public void write(UUID versionId, Path target) throws IOException {
		try (var output = Files.newOutputStream(target)) {
			var writer = XMLOutputFactory.newFactory().createXMLStreamWriter(output, "UTF-8");
			try {
				writer.writeStartDocument("UTF-8", "1.0");
				writer.writeStartElement("Catalogues");
				writeItems(writer, versionId, CatalogItemType.COPAYMENT_LIST_ACTIVE_SUBSTANCE, "CopaymentListActiveSubst");
				writeItems(writer, versionId, CatalogItemType.COPAYMENT_LIST_DRUG, "CopaymentListDrug");
				var page = PageRequest.of(0, 500, Sort.by("id"));
				while (true) {
					var slice = drugs.findByVersionId(versionId, page);
					for (var drug : slice) {
						writer.writeEmptyElement("Drug");
						attribute(writer, "activeSubstance", drug.getActiveSubstance());
						attribute(writer, "atc", drug.getAtc());
					}
					entityManager.clear();
					if (!slice.hasNext()) break;
					page = page.next();
				}
				writer.writeEndElement();
				writer.writeEndDocument();
			} finally {
				writer.close();
			}
		} catch (XMLStreamException ex) {
			throw new IOException("Unable to stage catalog DCI/ATC associations", ex);
		}
	}

	private void writeItems(XMLStreamWriter writer, UUID versionId, CatalogItemType type, String tag)
			throws XMLStreamException {
		var page = PageRequest.of(0, 500, Sort.by("id"));
		while (true) {
			var slice = items.findByVersionIdAndType(versionId, type, page);
			for (var item : slice) {
				writer.writeEmptyElement(tag);
				for (Map.Entry<String, Object> entry : item.getDetails().entrySet()) {
					attribute(writer, type == CatalogItemType.COPAYMENT_LIST_ACTIVE_SUBSTANCE
							&& entry.getKey().equals("atc") ? "aTC" : entry.getKey(), entry.getValue());
				}
			}
			entityManager.clear();
			if (!slice.hasNext()) break;
			page = page.next();
		}
	}

	private static void attribute(XMLStreamWriter writer, String name, Object value) throws XMLStreamException {
		if (value != null) writer.writeAttribute(name, value.toString());
	}
}
